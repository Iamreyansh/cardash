package app.cardash.home;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.location.LocationManager;
import android.media.AudioManager;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.speech.RecognizerIntent;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The home screen: a dock at the side, a dashboard, and pages of apps to swipe through.
 * Sizes are in units that are fitted to the display once, so the same code fills any screen.
 */
public class HomeActivity extends Activity {
    private static final int LOCATION = 1, SPEECH = 2, PICTURE = 3, SOUND = 4, GAP = 12;
    private static final int[] LIMITS = {0, 40, 50, 60, 70, 80, 90, 100, 110, 120, 130};

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService background = Executors.newSingleThreadExecutor();
    Look k;
    private FrameLayout frame, root, dock, area;
    FrameLayout sheet;
    private Pager pager;
    private LinearDots dots;
    private String built = "", sheetName;
    private boolean visible, wide, muted, fetching, showHidden;
    private long nextWeather, asked;
    /** Where the weather is from. */
    private double[] wxPlace;
    private Location known;
    private long nextKnown;
    private Sheets sheets;
    Fuel fuel;

    List<Apps.App> apps = new ArrayList<>();
    private Media media;
    private Weather weather;

    private MapView map;
    private View speedChip, muteButton;
    private TextView clock, clockSub, speed, speedUnit, song, artist, wxTitle, wxText, aqi, tripTitle, tripText, tripMore, mapNote;
    private ImageView art, play, prev, next, wxIcon;
    private Bar bar;
    private Bitmap artShown;

    // ---- Life ----
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Logic.units = prefs().getInt("units", Logic.unitsFor(Locale.getDefault().getCountry()));
        media = new Media(this, this::showMedia);
        sheets = new Sheets(this);
        fuel = Fuel.parse(prefs().getString("fuel", ""));
        weather = Weather.saved(this);
        frame = new FrameLayout(this) {
            /** The screen is built while it is first measured, so the first picture is already the finished one. */
            @Override protected void onMeasure(int w, int h) { fit(MeasureSpec.getSize(w), MeasureSpec.getSize(h)); super.onMeasure(w, h); }
        };
        // Newer Android draws apps behind its own bars; keep clear of them.
        frame.setOnApplyWindowInsetsListener((v, i) -> {
            v.setPadding(i.getSystemWindowInsetLeft(), i.getSystemWindowInsetTop(), i.getSystemWindowInsetRight(), i.getSystemWindowInsetBottom());
            return i;
        });
        setContentView(frame);
        IntentFilter f = new IntentFilter(Intent.ACTION_PACKAGE_ADDED);
        f.addAction(Intent.ACTION_PACKAGE_REMOVED);
        f.addAction(Intent.ACTION_PACKAGE_CHANGED);
        f.addDataScheme("package");
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(packages, f, Context.RECEIVER_NOT_EXPORTED); else registerReceiver(packages, f);
        Auto.listen(this);
        startUp();
    }

    /** Right after the car starts: the greeting, then the music, if the driver chose them. */
    private void startUp() {
        boolean fresh = Logic.started(SystemClock.elapsedRealtime(), prefs().getLong("up", 0));
        prefs().edit().putLong("up", SystemClock.elapsedRealtime()).apply();
        if (fresh) Welcome.maybe(getApplicationContext());
        if (fresh && prefs().getBoolean("resume", false)) main.postDelayed(() -> { if (!audio().isMusicActive()) media.press(KeyEvent.KEYCODE_MEDIA_PLAY); }, 9000);
    }

    private final BroadcastReceiver packages = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (i.getData() != null) Apps.forget(i.getData().getSchemeSpecificPart());
            loadApps();
        }
    };

    @Override protected void onResume() {
        super.onResume();
        visible = true;
        FloatBar.hide();
        DriveService.onChange = this::showDrive;
        Auto.onChange = this::showAuto;
        frame.postOnAnimation(() -> main.post(this::awake)); // After the picture, not before it.
    }

    private void awake() {
        if (!visible) return;
        DriveService.start(this);
        media.start();
        Auto.check(this);
        showAuto();
        if (apps.isEmpty()) loadApps();
        if ("Settings".equals(sheetName)) openSettings(); // Something may have been allowed meanwhile.
        main.removeCallbacks(everySecond);
        main.post(everySecond);
    }

    @Override protected void onPause() {
        visible = false;
        DriveService.onChange = Auto.onChange = null;
        Store.alive(this);
        main.removeCallbacks(everySecond);
        media.stop();
        super.onPause();
    }

    /** Another app is in front, most likely maps, and needs the memory more. The pictures come back from the disk. */
    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_UI_HIDDEN) MapView.clear();
    }

    @Override protected void onDestroy() {
        if (muted) mute();
        unregisterReceiver(packages);
        Auto.stop(this);
        background.shutdown();
        super.onDestroy();
    }

    /** The home button, while already at home. */
    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        closeSheet();
        if (pager != null) pager.go(0, visible);
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() { if (sheet != null) closeSheet(); else if (pager != null) pager.go(0, true); }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        super.onRequestPermissionsResult(code, names, results);
        DriveService.start(this);
        // An answer this quick means Android showed nothing, because it was refused for good. Only the system's own page can allow it now.
        if (SystemClock.elapsedRealtime() - asked < 500 && !DriveService.allowed(this)) go(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null)));
        nextWeather = 0;
        if ("Settings".equals(sheetName)) openSettings();
    }

    private final Runnable everySecond = new Runnable() {
        @Override public void run() {
            if (!visible) return;
            main.postDelayed(this, 1000 - SystemClock.elapsedRealtime() % 1000);
            if (root == null) return;
            if (wantLight() != k.light) { rebuild(); return; }
            showClock();
            showDrive();
            showProgress();
            if (++ticks % 60 == 0) Store.alive(HomeActivity.this);
            if (bar != null) bar.set(Media.progress(media.allowed ? media.current() : null));
            if (SystemClock.elapsedRealtime() > nextWeather && !fetching) fetchWeather();
        }
    };

    private int ticks;
    private String shownProgress = "";

    /** The words on the right of the two install rows. */
    private void showProgress() {
        if (!"Settings".equals(sheetName) && !Auto.NAME.equals(sheetName)) return;
        String now = sheets.autoValue() + sheets.updateValue();
        if (now.equals(shownProgress)) return;
        shownProgress = now;
        if (Auto.NAME.equals(sheetName)) sheets.auto(); else openSettings();
    }

    /** Android's question before an install, what became of it, and a phone that has just connected. */
    private void showAuto() {
        if (!visible) return;
        showProgress();
        if (Install.message != null) { Toast.makeText(this, Install.message, Toast.LENGTH_LONG).show(); Install.message = null; }
        if (Install.question != null) {
            // Not while Android installs it, because a second yes would break that. An older question must close first, or Android shows that one again.
            if (!Install.running(this, Install.asksFor) && go(Install.question.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK))) Install.asked = SystemClock.elapsedRealtime();
            Install.question = null;
        } else if (Auto.waiting && Auto.on(this) && Auto.app(this).equals(Auto.APP)) {
            Auto.waiting = false;
            if (go(Auto.screen())) FloatBar.show(this, k);
        }
    }

    /** The phone's screen, or the page that sets it up. */
    void openAndroidAuto() {
        Intent i = Auto.live && Auto.app(this).equals(Auto.APP) ? Auto.screen() : Auto.open(this);
        if (i == null || !go(i)) sheets.auto(); else FloatBar.show(this, k);
    }

    @SuppressWarnings("deprecation")
    void pick(boolean picture) {
        try {
            startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType(picture ? "image/*" : "audio/*"), picture ? PICTURE : SOUND);
        } catch (RuntimeException e) {
            say("This display has no app for choosing files");
        }
    }

    private void picked(boolean picture, Uri from) {
        Context c = getApplicationContext();
        background.execute(() -> {
            boolean ok = picture ? CarArt.save(c, from) : Welcome.save(c, from);
            main.post(() -> {
                if (!ok) say(picture ? "Couldn't open that picture" : "Couldn't use that file. Choose a sound under 5 MB");
                else if (picture) sheets.saveCar(CarArt.OWN, prefs().getInt("car colour", 1));
                else sheets.saveVoice(Welcome.OWN);
            });
        });
    }

    SharedPreferences prefs() { return Store.prefs(this); }

    private void loadApps() {
        Apps.load(this, list -> {
            apps = list;
            if (root == null) return;
            int at = pager.page;
            fillDock();
            fillPages();
            pager.go(at, false);
        });
    }

    private void fetchWeather() {
        double[] at = place();
        if (at == null) { nextWeather = SystemClock.elapsedRealtime() + 10000; showWeather(); return; }
        fetching = true;
        background.execute(() -> {
            Weather w = Weather.fetch(getApplicationContext(), at[0], at[1]);
            main.post(() -> {
                fetching = false;
                nextWeather = SystemClock.elapsedRealtime() + (w == null ? 20000 : 15 * 60000); // Offline right after startup is normal.
                if (w != null) { weather = w; wxPlace = at; }
                showWeather();
            });
        });
    }

    /** Where the car is now, else where it was last, else null. */
    private double[] place() {
        Location l = DriveService.place != null ? DriveService.place : known;
        if (l == null && SystemClock.elapsedRealtime() > nextKnown && DriveService.allowed(this)) {
            nextKnown = SystemClock.elapsedRealtime() + 20000;
            try {
                LocationManager m = (LocationManager) getSystemService(LOCATION_SERVICE);
                for (String p : m.getProviders(true)) {
                    Location x = m.getLastKnownLocation(p);
                    if (x != null && (l == null || x.getElapsedRealtimeNanos() > l.getElapsedRealtimeNanos())) l = x;
                }
            } catch (SecurityException e) { /* Not allowed yet. */ }
            known = l;
        }
        if (l != null) return new double[] {l.getLatitude(), l.getLongitude()};
        return prefs().contains("lat") ? new double[] {prefs().getFloat("lat", 0), prefs().getFloat("lon", 0)} : null;
    }

    private boolean wantLight() {
        int look = prefs().getInt("look", 0);
        if (look != 0) return look == 1;
        double[] at = place();
        if (at != null && Store.clockSet()) return Logic.isDay(Store.now(), at[0], at[1]);
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        return hour >= 7 && hour < 18;
    }

    // ---- Building blocks ----
    int px(float units) { return k.px(units); }

    /** Real pixels, unlike everything inside the cards. */
    static <V extends View> V at(ViewGroup in, V v, int x, int y, int w, int h) {
        FrameLayout.LayoutParams l = new FrameLayout.LayoutParams(Math.max(1, w), Math.max(1, h));
        l.leftMargin = x;
        l.topMargin = y;
        in.addView(v, l);
        return v;
    }

    FrameLayout card(ViewGroup in, int x, int y, int w, int h) {
        FrameLayout f = new FrameLayout(this);
        f.setBackground(k.round(k.card, 28));
        f.setClipToOutline(true);
        return at(in, f, x, y, w, h);
    }

    TextView text(ViewGroup in, String s, float size, Typeface face, int colour, int gravity, int x, int y, int w, int h) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(size));
        t.setTypeface(face);
        t.setTextColor(colour);
        t.setIncludeFontPadding(false);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setGravity(gravity | Gravity.CENTER_VERTICAL);
        return at(in, t, x, y, w, h);
    }

    ImageView icon(ViewGroup in, int res, int colour, int x, int y, int size) {
        ImageView i = new ImageView(this);
        i.setImageResource(res);
        i.setImageTintList(ColorStateList.valueOf(colour));
        return at(in, i, x, y, size, size);
    }

    FrameLayout button(ViewGroup in, String label, int back, float radius, int x, int y, int w, int h, Runnable tap) {
        FrameLayout b = new FrameLayout(this);
        b.setBackground(k.touch(back, radius));
        b.setContentDescription(label);
        b.setFocusable(true);
        b.setOnClickListener(v -> tap.run());
        return at(in, b, x, y, w, h);
    }

    /** A round button. Returns its picture. */
    ImageView round(ViewGroup in, String label, int res, int back, int ink, int x, int y, int size, Runnable tap) {
        int i = Math.round(size * .46f);
        return icon(button(in, label, back, size / k.u / 2, x, y, size, size, tap), res, ink, (size - i) / 2, (size - i) / 2, i);
    }

    int pill(ViewGroup in, String label, int res, int x, int y, int h, Runnable tap) {
        Paint m = new Paint();
        m.setTypeface(Look.bold);
        m.setTextSize(px(18));
        int w = Math.round(m.measureText(label)) + px(18) * 2 + px(28) + px(3);
        FrameLayout b = button(in, label, k.pill, 40, x, y, w, h, tap);
        icon(b, res, k.pillInk, px(16), (h - px(22)) / 2, px(22));
        text(b, label, 18, Look.bold, k.pillInk, Gravity.START, px(46), 0, w - px(50), h);
        return w;
    }

    private static void set(TextView t, String s) { if (!TextUtils.equals(t.getText(), s)) t.setText(s); }
    private static void show(View v, boolean on) { int s = on ? View.VISIBLE : View.GONE; if (v.getVisibility() != s) v.setVisibility(s); }
    void say(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    // ---- The screen ----
    /** Lays everything out again if the room for it changed: first start, turned, or split screen. */
    private void fit(int w, int h) {
        w -= frame.getPaddingLeft() + frame.getPaddingRight();
        h -= frame.getPaddingTop() + frame.getPaddingBottom();
        if (w <= 0 || h <= 0 || built.equals(w + "x" + h)) return;
        built = w + "x" + h;
        rebuild();
        if (!prefs().getBoolean("set up", false)) openSettings();
    }

    void rebuild() {
        String[] size = built.split("x");
        int w = Integer.parseInt(size[0]), h = Integer.parseInt(size[1]), page = pager == null ? 0 : pager.page;
        String open = sheetName;
        wide = w >= h;
        k = new Look(this, wantLight(), Math.max(.4f, wide ? Math.min(w / 1000f, h / 560f) : Math.min(w / 600f, h / 960f)));
        Apps.iconSize(px(78));
        sheet = null;
        sheetName = null;
        root = new FrameLayout(this);
        root.setBackgroundColor(k.canvas);
        // Android 15 and newer draw this screen under the status bar, so its signs have to fit our background.
        if (Build.VERSION.SDK_INT >= 35 && getWindow().getInsetsController() != null) getWindow().getInsetsController().setSystemBarsAppearance(k.light ? android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS : 0, android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        int bar = px(wide ? 92 : 96);
        dock = at(root, new FrameLayout(this), 0, wide ? 0 : h - bar, wide ? bar : w, wide ? h : bar);
        area = at(root, new FrameLayout(this), wide ? bar : 0, 0, wide ? w - bar : w, wide ? h : h - bar);
        pager = new Pager(this, n -> showPage());
        FrameLayout.LayoutParams all = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        area.addView(pager, all);
        int aw = wide ? w - bar : w, ah = wide ? h : h - bar;
        dots = at(area, new LinearDots(this, k), 0, ah - px(22), aw, px(16));
        FrameLayout dash = new FrameLayout(this);
        pager.addView(dash);
        buildDash(dash, aw, ah);
        fillDock();
        if (!apps.isEmpty()) fillPages(); // At the very start they follow a moment later, so the dashboard is there sooner.
        frame.removeAllViews();
        frame.setBackgroundColor(k.canvas);
        frame.addView(root, all);
        pager.page = Math.min(page, pager.getChildCount() - 1);
        showPage();
        showClock();
        showDrive();
        showWeather();
        showMedia();
        if ("Settings".equals(open)) openSettings(); else if ("Where to?".equals(open)) openPlaces(); else if (Auto.NAME.equals(open)) sheets.auto(); else if ("Your car".equals(open)) sheets.car();
    }

    private void buildDash(FrameLayout in, int w, int h) {
        int g = px(GAP), left = wide ? 0 : g, right = w - g, top = g, bottom = wide ? h - g : h;
        int iw = right - left, ih = bottom - top;
        if (!wide) {
            int mh = Math.round(ih * .42f), low = Math.max(px(150), Math.round(ih * .2f));
            buildMap(card(in, left, top, iw, mh), iw, mh);
            int uh = ih - mh - low - 2 * g, half = (iw - g) / 2;
            buildMusic(card(in, left, top + mh + g, iw, uh), iw, uh);
            buildWeather(card(in, left, bottom - low, half, low), half, low);
            buildTrip(card(in, right - half, bottom - low, half, low), half, low);
        } else if (iw > ih * 2.15f) { // Very wide displays get three columns.
            int side = Math.max(px(270), Math.round(iw * .24f)), mid = Math.max(px(340), Math.round(iw * .3f)), mw = iw - side - mid - 2 * g, half = (ih - g) / 2;
            buildMap(card(in, left, top, mw, ih), mw, ih);
            buildMusic(card(in, left + mw + g, top, mid, ih), mid, ih);
            buildWeather(card(in, right - side, top, side, half), side, half);
            buildTrip(card(in, right - side, bottom - half, side, half), side, half);
        } else {
            int mw = Math.round((iw - g) * .55f), rw = iw - g - mw, low = Math.max(px(158), Math.round(ih * .33f)), uh = ih - g - low, half = (rw - g) / 2, x = left + mw + g;
            buildMap(card(in, left, top, mw, ih), mw, ih);
            buildMusic(card(in, x, top, rw, uh), rw, uh);
            buildWeather(card(in, x, bottom - low, half, low), half, low);
            buildTrip(card(in, right - half, bottom - low, half, low), half, low);
        }
    }

    private void buildMap(FrameLayout c, int w, int h) {
        int m = px(16), ph = px(54);
        map = at(c, new MapView(this, k), 0, 0, w, h);
        button(c, "Open the map", Color.TRANSPARENT, 28, 0, 0, w, h, this::openMaps);
        mapNote = text(c, "", 17, Look.medium, k.soft, Gravity.CENTER, m, h / 2 + px(54), w - 2 * m, px(30));
        pill(c, "Where to?", R.drawable.ic_search, m, m, ph, this::openPlaces);
        int s = px(54);
        round(c, "Work", R.drawable.ic_work, k.card, k.ink, w - m - s, m, s, () -> openPlace("Work"));
        round(c, "Home", R.drawable.ic_home, k.card, k.ink, w - m - 2 * s - px(10), m, s, () -> openPlace("Home"));
        int cw = px(132), ch = px(104);
        FrameLayout chip = at(c, new FrameLayout(this), m, h - m - ch, cw, ch);
        chip.setBackground(k.round(k.card, 24));
        speed = text(chip, "", 56, Look.bold, k.ink, Gravity.CENTER, 0, px(10), cw, px(58));
        speedUnit = text(chip, "", 17, Look.medium, k.soft, Gravity.CENTER, 0, px(70), cw, px(24));
        speedChip = chip;
        TextView credit = text(c, "\u00a9 OpenStreetMap", 11, Look.medium, k.light ? 0xFF3C3F46 : 0xFFD0D3DA, Gravity.CENTER, w - px(120), h - px(28), px(106), px(18));
        credit.setBackground(k.round(k.light ? 0xD9FFFFFF : 0xB3121316, 9));
        show(credit, prefs().getBoolean("map", true));
    }

    private void buildMusic(FrameLayout c, int w, int h) {
        GradientDrawable deep = new GradientDrawable(GradientDrawable.Orientation.TL_BR, Look.DEEP[prefs().getInt("theme", 0) % Look.DEEP.length]);
        deep.setCornerRadius(px(28));
        c.setBackground(deep);
        int m = px(20), big = px(76), small = px(58), controls = h - m - big, soft = 0xFFB9C4E0;
        boolean tall = controls > px(290); // Room for a large cover above the words.
        int cover = tall ? Math.min(w - 2 * m, controls - px(130)) : Math.min(px(112), controls - m - px(44));
        art = new ImageView(this);
        at(c, art, tall ? (w - cover) / 2 : m, m, cover, cover);
        int tx = tall ? m : 2 * m + cover - px(2), ty = tall ? m + cover + px(16) : m + (cover - px(64)) / 2, tw = w - tx - m;
        song = text(c, "", 25, Look.bold, Color.WHITE, tall ? Gravity.CENTER : Gravity.START, tx, ty, tw, px(34));
        artist = text(c, "", 18, Look.medium, soft, tall ? Gravity.CENTER : Gravity.START, tx, ty + px(35), tw, px(28));
        FrameLayout open = button(c, "Open the music app", Color.TRANSPARENT, 28, 0, 0, w, controls - px(24), this::openPlayer);
        open.bringToFront();
        bar = at(c, new Bar(this, k), m, controls - px(24), w - 2 * m, px(6));
        int glass = 0x24FFFFFF, cy = controls + (big - small) / 2, mid = w / 2, step = Math.min(px(88), (w - 2 * m - small) / 4 + px(2));
        prev = round(c, "Previous song", R.drawable.ic_prev, glass, Color.WHITE, mid - step - small / 2, cy, small, () -> key(KeyEvent.KEYCODE_MEDIA_PREVIOUS));
        play = round(c, "Play or pause", R.drawable.ic_play, Color.WHITE, 0xFF121316, mid - big / 2, controls, big, () -> key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));
        next = round(c, "Next song", R.drawable.ic_next, glass, Color.WHITE, mid + step - small / 2, cy, small, () -> key(KeyEvent.KEYCODE_MEDIA_NEXT));
        muteButton = (View) round(c, "Mute", muted ? R.drawable.ic_muted : R.drawable.ic_sound, muted ? Look.OVER : Color.TRANSPARENT, Color.WHITE, w - m - small + px(6), cy, small, this::mute).getParent();
        artShown = null;
    }

    private void buildWeather(FrameLayout c, int w, int h) {
        int m = px(18), y = Math.max(m, (h - px(126)) / 2);
        wxIcon = icon(c, R.drawable.ic_cloud, k.ink, w - m - px(40), y + px(2), px(40));
        wxTitle = text(c, "", 42, Look.bold, k.ink, Gravity.START, m, y, w - 2 * m - px(44), px(48));
        wxText = text(c, "", 17, Look.medium, k.soft, Gravity.START, m, y + px(50), w - 2 * m, px(26));
        aqi = text(c, "", 15, Look.bold, k.ink, Gravity.CENTER, m, y + px(90), px(96), px(34));
        button(c, "Weather", Color.TRANSPARENT, 28, 0, 0, w, h, () -> { nextWeather = 0; if (place() == null) say("Allow location in Settings to see the weather"); else if (weather != null) sheets.weather(weather); });
    }

    private void buildTrip(FrameLayout c, int w, int h) {
        int m = px(18), y = Math.max(m, (h - px(126)) / 2);
        CarArt car = CarArt.chosen(this);
        if (car != null) { // Above the figures, at the right, as large as there is room for.
            int cw = Math.min(Math.min(px(170), w - 2 * m - px(74)), 2 * (y + px(20)));
            at(c, new CarView(this, car), w - m - cw, y + px(30) - cw / 2, cw, cw * 124 / 236);
        }
        tripText = text(c, "", 17, Look.medium, k.soft, Gravity.START, m, y, w - 2 * m, px(26));
        tripTitle = text(c, "", 34, Look.bold, k.ink, Gravity.START, m, y + px(30), w - 2 * m, px(44));
        tripMore = text(c, "", 17, Look.medium, k.soft, Gravity.START, m, y + px(92), w - 2 * m, px(26));
        button(c, "Trips, fuel and reminders", Color.TRANSPARENT, 28, 0, 0, w, h, () -> { if (sheets.due() != null) sheets.care(); else if (fuel.last() != null) sheets.fuel(); else sheets.trips(); });
    }

    // ---- The dock ----
    void fillDock() {
        if (dock == null) return;
        dock.removeAllViews();
        int w = dock.getLayoutParams().width, h = dock.getLayoutParams().height, s = px(58);
        List<Apps.App> list = Apps.dock(this, apps);
        int first = wide ? px(96) : px(112), room = (wide ? h : w) - first - s - px(18), step = Math.min(px(86), Math.max(s + px(6), room / 3));
        clock = text(dock, "", wide ? 25 : 28, Look.bold, k.ink, Gravity.CENTER, 0, wide ? px(20) : px(20), wide ? w : px(112), px(34));
        clockSub = text(dock, "", 14, Look.medium, k.soft, Gravity.CENTER, 0, wide ? px(52) : px(54), wide ? w : px(112), px(20));
        for (int i = 0; i < list.size(); i++) {
            Apps.App a = list.get(i);
            if ((i + 1) * step > room + px(12)) break; // A very low screen has room for fewer.
            int along = first + i * step + (step - s) / 2;
            FrameLayout b = button(dock, a.name, Color.TRANSPARENT, 16, wide ? (w - s) / 2 : along, wide ? along : (h - s) / 2, s, s, () -> open(a));
            ImageView v = at(b, new ImageView(this), 0, 0, s, s);
            Apps.icon(this, a.id, v::setImageBitmap);
        }
        round(dock, "Dashboard and apps", R.drawable.ic_apps, k.card, k.ink, wide ? (w - s) / 2 : w - s - px(18), wide ? h - s - px(18) : (h - s) / 2, s, () -> {
            boolean was = sheet != null;
            closeSheet();
            if (!was) pager.go(pager.page == 0 ? 1 : 0, true);
        });
        showClock();
    }

    // ---- Pages of apps ----
    private void fillPages() {
        if (pager == null) return;
        while (pager.getChildCount() > 1) pager.removeViewAt(1);
        String[] size = built.split("x");
        int bar = px(wide ? 92 : 96), w = Integer.parseInt(size[0]) - (wide ? bar : 0), h = Integer.parseInt(size[1]) - (wide ? 0 : bar);
        int m = px(14), columns = Math.max(3, (w - 2 * m) / px(168)), rows = Math.max(1, (h - px(36)) / px(156));
        int cw = (w - 2 * m) / columns, ch = (h - px(36)) / rows, s = px(78);
        List<Apps.App> list = new ArrayList<>();
        for (Apps.App a : apps) if (!a.hidden || showHidden) list.add(a);
        FrameLayout page = null;
        for (int i = 0; i < list.size(); i++) {
            int n = i % (columns * rows);
            if (n == 0) { page = new FrameLayout(this); pager.addView(page); }
            Apps.App a = list.get(i);
            FrameLayout b = button(page, a.name, Color.TRANSPARENT, 24, m + n % columns * cw + px(4), px(12) + n / columns * ch, cw - px(8), ch - px(4), () -> open(a));
            int y = Math.max(0, (ch - px(4) - s - px(38)) / 2), bw = cw - px(8);
            ImageView v = at(b, new ImageView(this), (bw - s) / 2, y, s, s);
            Apps.icon(this, a.id, v::setImageBitmap);
            b.setOnLongClickListener(x -> { sheets.app(a); return true; });
            if (a.hidden) b.setAlpha(.45f);
            text(b, a.name, 18, Look.medium, k.ink, Gravity.CENTER, px(2), y + s + px(8), bw - px(4), px(28));
        }
        pager.page = Math.min(pager.page, pager.getChildCount() - 1);
        showPage();
    }

    private void showPage() {
        if (dots == null || pager == null) return;
        dots.set(pager.getChildCount(), pager.page);
        if (sheet != null) dots.setVisibility(View.INVISIBLE);
    }

    void hide(Apps.App a) {
        if (a.id.equals("/settings")) { say("This one has to stay"); return; }
        Set<String> hidden = Apps.hidden(this);
        a.hidden = hidden.add(a.id);
        if (!a.hidden) hidden.remove(a.id);
        prefs().edit().putStringSet("hidden", hidden).apply();
        say(a.name + (a.hidden ? " is hidden. Settings can show it again" : " is back"));
        int at = pager.page;
        fillPages();
        pager.go(at, false);
    }

    private void open(Apps.App a) {
        if (a.video && prefs().getBoolean("lock", true) && DriveService.moving()) { say(a.name + " opens when the car has stopped"); return; }
        if (a.own()) { page(a.id); return; } // Not in the dock by itself: that place is for maps, music and calls.
        if (!go(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(ComponentName.unflattenFromString(a.id)))) { say("Couldn't open " + a.name); return; }
        Apps.opened(this, a.id);
        FloatBar.show(this, k);
        main.postDelayed(this::fillDock, 600); // Behind the app that is opening.
    }

    private void page(String id) {
        switch (id) {
            case "/yt": case "/ytm":
                try { startActivity(new Intent(this, WebActivity.class).setData(Uri.parse(id.equals("/yt") ? WebActivity.VIDEO : WebActivity.MUSIC)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (RuntimeException e) { say("This display can't open web pages"); }
                break;
            case "/auto": openAndroidAuto(); break;
            case "/fuel": sheets.fuel(); break;
            case "/trips": sheets.trips(); break;
            case "/parked": sheets.parked(); break;
            case "/care": sheets.care(); break;
            case "/quick": sheets.controls(); break;
            default: openSettings();
        }
    }

    // ---- What it shows ----
    private void showClock() {
        if (clock == null) return;
        Date d = new Date(Store.now());
        boolean h24 = android.text.format.DateFormat.is24HourFormat(this), set = Store.clockSet();
        set(clock, set ? new SimpleDateFormat(h24 ? "HH:mm" : "h:mm", Locale.ROOT).format(d) : "--:--");
        set(clockSub, set ? new SimpleDateFormat(wide ? "EEE d" : "EEE, d MMM", Locale.ENGLISH).format(d) : "");
    }

    void showDrive() {
        if (root == null) return;
        double kmh = DriveService.kmh, v = Logic.dist(kmh);
        int limit = prefs().getInt("limit", 0);
        Logic.Trip t = DriveService.trip;
        boolean drive = t.mode == Logic.Trip.DRIVE, over = limit > 0 && v > limit;
        show(speedChip, drive || kmh > 3);
        set(speed, kmh < 0 ? "--" : String.valueOf(Math.round(v)));
        speed.setTextColor(over ? Look.OVER : k.ink);
        set(speedUnit, kmh < 0 ? "no GPS" : Logic.speedUnit());

        boolean on = prefs().getBoolean("map", true);
        double[] at = place();
        if (at != null && wxPlace != null && Math.abs(at[0] - wxPlace[0]) + Math.abs(at[1] - wxPlace[1]) > .25) { wxPlace = null; nextWeather = 0; } // Some 25 km further.
        if (at != null) map.at(at[0], at[1], DriveService.place != null ? DriveService.place.getBearing() : 0, kmh, on);
        set(mapNote, at == null ? DriveService.allowed(this) ? "Waiting for GPS" : "Allow location to see the map" : "");

        Logic.DriveLog log = DriveService.log(this);
        Calendar midnight = Calendar.getInstance();
        midnight.setTimeInMillis(Store.now());
        midnight.set(Calendar.HOUR_OF_DAY, 0);
        midnight.set(Calendar.MINUTE, 0);
        midnight.set(Calendar.SECOND, 0);
        if (t.mode != Logic.Trip.READY) {
            set(tripText, drive ? "This trip" : "Last trip");
            set(tripTitle, String.format(Locale.ROOT, "%.1f %s", Logic.dist(t.km), Logic.distUnit()));
            set(tripMore, t.minutes() + " min");
            if (fuel.last() != null) set(tripMore, t.minutes() + " min, " + range() + " left");
        } else {
            set(tripText, "Today");
            set(tripTitle, Math.round(Logic.dist(log.since(midnight.getTimeInMillis()))) + " " + Logic.distUnit());
            set(tripMore, Math.round(Logic.dist(log.since(midnight.getTimeInMillis() - 6 * 86400000L))) + " " + Logic.distUnit() + " this week");
        }
        if (!drive && fuel.last() != null) {
            set(tripText, "Fuel for");
            set(tripTitle, range());
            set(tripMore, "Mileage " + String.format(Locale.ROOT, "%.1f", fuel.kmpl()) + " km/L");
        }
        String due = drive ? null : sheets.due();
        tripMore.setTextColor(due == null ? k.soft : k.light ? 0xFFB45309 : Look.WARN);
        if (due != null) set(tripMore, due);
    }

    String range() { return Math.round(Logic.dist(fuel.range(DriveService.log(this).total))) + " " + Logic.distUnit(); }

    void saveFuel() { prefs().edit().putString("fuel", fuel.save()).apply(); showDrive(); }

    private void showWeather() {
        if (root == null) return;
        Weather w = weather;
        long age = w == null ? 0 : Math.max(0, Store.now() - w.at);
        if (w != null && (age > 2 * 3600000L || !Store.clockSet())) w = null; // Too old to be true.
        boolean alert = w != null && w.sky.alert != null && age < 3600000L;
        View card = (View) wxTitle.getParent();
        ((GradientDrawable) card.getBackground()).setColor(alert ? Look.WARN : k.card);
        int ink = alert ? 0xFF1C1300 : k.ink, soft = alert ? 0xFF4A3400 : k.soft;
        wxTitle.setTextColor(ink);
        wxText.setTextColor(soft);
        wxIcon.setImageTintList(ColorStateList.valueOf(ink));
        wxTitle.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(w == null || alert ? 25 : 42));
        set(wxTitle, w == null ? "Weather" : alert ? w.sky.alert : Logic.deg(w.temp));
        set(wxText, w == null ? place() == null ? "Needs location" : fetching ? "Loading" : "No internet" : w.sky.text);
        wxIcon.setImageResource(w == null ? R.drawable.ic_offline : weatherIcon(w.sky.icon));
        show(aqi, w != null && w.aqi > 0);
        if (w != null && w.aqi > 0) {
            int band = Logic.band(w.aqi, w.india ? Logic.AQI_TOP : Logic.US_TOP);
            set(aqi, "AQI " + w.aqi);
            aqi.setBackground(k.round(Logic.AQI_COLOUR[band], 17));
            aqi.setTextColor(band >= 4 ? Color.WHITE : 0xFF121316);
            aqi.setContentDescription("Air quality " + w.aqi + ", " + (w.india ? Logic.AQI_WORD : Logic.US_WORD)[band]);
        }
    }

    static int weatherIcon(String s) {
        switch (s) {
            case "sun": return R.drawable.ic_sun;
            case "moon": return R.drawable.ic_moon;
            case "fog": return R.drawable.ic_fog;
            case "storm": return R.drawable.ic_storm;
            case "snow": return R.drawable.ic_snow;
            case "rain": return R.drawable.ic_rain;
            case "wind": return R.drawable.ic_wind;
            case "hot": return R.drawable.ic_hot;
            default: return R.drawable.ic_cloud;
        }
    }

    // ---- Music and sound ----
    AudioManager audio() { return (AudioManager) getSystemService(AUDIO_SERVICE); }

    private void showMedia() {
        if (root == null) return;
        MediaController m = media.allowed ? media.current() : null;
        boolean on = m != null ? Media.playing(m) : !media.allowed && audio().isMusicActive();
        String title = m == null ? null : Media.title(m), by = m == null ? null : Media.artist(m);
        set(song, !media.allowed ? "Show what's playing" : m == null ? "Nothing playing" : title == null ? "Playing" : title);
        set(artist, !media.allowed ? "Tap to allow" : m == null ? "Tap to open your music" : by == null ? "" : by);
        play.setImageResource(on ? R.drawable.ic_pause : R.drawable.ic_play);
        prev.setAlpha(!media.allowed || Media.can(m, PlaybackState.ACTION_SKIP_TO_PREVIOUS) ? 1 : .35f);
        next.setAlpha(!media.allowed || Media.can(m, PlaybackState.ACTION_SKIP_TO_NEXT) ? 1 : .35f);
        bar.set(Media.progress(m));
        Bitmap b = Media.art(m);
        if (b != null && b == artShown) return;
        artShown = b;
        if (b == null || b.isRecycled()) {
            int in = art.getLayoutParams().width * 3 / 10;
            art.setPadding(in, in, in, in);
            art.setBackground(k.round(0x24FFFFFF, 20));
            art.setImageResource(R.drawable.ic_music);
        } else {
            art.setPadding(0, 0, 0, 0);
            art.setBackground(null);
            art.setImageBitmap(rounded(b, art.getLayoutParams().width, px(20)));
        }
    }

    /** A copy just as large as it is shown, so the player's big picture can go. */
    private static Bitmap rounded(Bitmap b, int size, int radius) {
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Bitmap soft = Build.VERSION.SDK_INT >= 26 && b.getConfig() == Bitmap.Config.HARDWARE ? b.copy(Bitmap.Config.ARGB_8888, false) : b;
        BitmapShader s = new BitmapShader(soft, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        float z = size / (float) Math.min(b.getWidth(), b.getHeight());
        Matrix m = new Matrix();
        m.setScale(z, z);
        m.postTranslate((size - b.getWidth() * z) / 2, (size - b.getHeight() * z) / 2);
        s.setLocalMatrix(m);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        p.setShader(s);
        new Canvas(out).drawRoundRect(0, 0, size, size, radius, radius, p);
        return out;
    }

    private void openPlayer() {
        if (!media.allowed) { allowMedia(); return; }
        MediaController m = media.current();
        Apps.App a = Apps.find(apps, m == null ? media.lastApp() : m.getPackageName());
        if (a == null) a = Apps.music(apps);
        if (a == null) say("No music app found on this display"); else open(a);
    }

    private void allowMedia() { if (!go(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))) say("This display's settings have no page for notification access"); }

    private void key(int code) {
        if (media.press(code) || code != KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) return;
        // Nothing was playing. If the last player does not wake up by itself, open it.
        main.postDelayed(() -> { if (visible && media.allowed && media.current() == null && !audio().isMusicActive()) openPlayer(); }, 2000);
    }

    /** Mute holds audio focus, so players pause and later go on. Many car displays refuse volume changes from added apps; this still works there. */
    private final AudioManager.OnAudioFocusChangeListener focus = change -> { if (change == AudioManager.AUDIOFOCUS_LOSS && muted) { muted = false; volume(false); showMute(); } };

    @SuppressWarnings("deprecation")
    private void mute() {
        if (muted) audio().abandonAudioFocus(focus);
        else if (audio().requestAudioFocus(focus, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return;
        muted = !muted;
        volume(muted);
        showMute();
    }

    private void volume(boolean off) {
        if (Build.VERSION.SDK_INT < 23) return;
        try { audio().adjustStreamVolume(AudioManager.STREAM_MUSIC, off ? AudioManager.ADJUST_MUTE : AudioManager.ADJUST_UNMUTE, 0); } catch (RuntimeException e) { /* Not allowed here: pausing the player is enough. */ }
    }

    private void showMute() {
        if (muteButton == null) return;
        muteButton.setBackground(k.touch(muted ? Look.OVER : Color.TRANSPARENT, 40));
        muteButton.setContentDescription(muted ? "Unmute" : "Mute");
        ((ImageView) ((ViewGroup) muteButton).getChildAt(0)).setImageResource(muted ? R.drawable.ic_muted : R.drawable.ic_sound);
    }

    // ---- Opening things ----
    boolean go(Intent i) {
        try {
            startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | (Intent.ACTION_MAIN.equals(i.getAction()) ? Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED : 0)));
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private void openMaps() {
        if (!DriveService.allowed(this)) { allowLocation(); return; }
        String m = Apps.maps(this);
        Intent i = m != null ? getPackageManager().getLaunchIntentForPackage(m) : new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0"));
        if (i == null || !go(i)) say("Install a maps app first, such as Google Maps or Organic Maps"); else FloatBar.show(this, k);
    }

    void drive(Intent i) { if (go(i)) { FloatBar.show(this, k); closeSheet(); } else say("Install a maps app first, such as Google Maps or Organic Maps"); }

    private void openPlace(String name) {
        String to = prefs().getString("place " + name, null);
        if (to == null) askPlace(name); else drive(Apps.directions(this, to));
    }

    // ---- Sheets ----
    FrameLayout openSheet(String name) {
        boolean again = name.equals(sheetName);
        if (sheet != null) area.removeView(sheet);
        sheetName = name;
        dots.setVisibility(View.INVISIBLE);
        int g = px(GAP), w = area.getLayoutParams().width - (wide ? g : 2 * g), h = area.getLayoutParams().height - (wide ? 2 : 1) * g;
        sheet = card(area, wide ? 0 : g, g, w, h);
        sheet.setClickable(true);
        text(sheet, name, 32, Look.bold, k.ink, Gravity.START, px(28), px(16), w - px(130), px(56));
        round(sheet, "Close", R.drawable.ic_close, k.line, k.ink, w - px(72), px(16), px(56), this::closeSheet);
        if (!again) {
            sheet.setAlpha(0);
            sheet.setTranslationY(px(30));
            sheet.animate().alpha(1).translationY(0).setDuration(200).withLayer();
        }
        return sheet;
    }

    void closeSheet() {
        if (sheet == null) return;
        keyboard(sheet, false);
        prefs().edit().putBoolean("set up", true).apply(); // Settings is the first thing shown until then.
        FrameLayout s = sheet;
        sheet = null;
        sheetName = null;
        showPage(); // The dots come back, except on the dashboard.
        s.animate().alpha(0).translationY(px(30)).setDuration(150).withLayer().withEndAction(() -> { if (s.getParent() != null) ((ViewGroup) s.getParent()).removeView(s); });
    }

    private void keyboard(View v, boolean on) {
        InputMethodManager m = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (on) m.showSoftInput(v, InputMethodManager.SHOW_IMPLICIT); else m.hideSoftInputFromWindow(v.getWindowToken(), 0);
    }

    private EditText field(FrameLayout in, String hint, String action, Apps.Ready<String> done) {
        int w = in.getLayoutParams().width - px(56), h = px(66);
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setHintTextColor(k.soft);
        e.setTextColor(k.ink);
        e.setTypeface(Look.medium);
        e.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(22));
        e.setBackground(k.round(k.line, 33));
        e.setPadding(px(26), 0, h + px(10), 0);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        e.setImeOptions(EditorInfo.IME_ACTION_GO | EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN);
        at(in, e, px(28), px(88), w, h);
        Runnable go = () -> { String s = e.getText().toString().trim(); if (!s.isEmpty()) done.on(s); };
        e.setOnEditorActionListener((v, id, k) -> { go.run(); return true; });
        round(in, action, R.drawable.ic_go, k.pill, k.pillInk, px(28) + w - h + px(5), px(93), h - px(10), go);
        Intent speak = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_PROMPT, hint);
        if (getPackageManager().resolveActivity(speak, 0) != null) { // Speaking is safer than typing.
            e.setPadding(px(26), 0, 2 * h + px(10), 0);
            round(in, "Say it", R.drawable.ic_mic, Color.TRANSPARENT, k.ink, px(28) + w - 2 * h + px(5), px(93), h - px(10), () -> {
                heard = done;
                try { startActivityForResult(speak, SPEECH); } catch (RuntimeException x) { say("Voice typing doesn't work on this display"); }
            });
        }
        return e;
    }

    private Apps.Ready<String> heard;

    @SuppressWarnings("deprecation")
    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if ((code == PICTURE || code == SOUND) && result == RESULT_OK && data != null && data.getData() != null) { picked(code == PICTURE, data.getData()); return; }
        List<String> said = code == SPEECH && result == RESULT_OK && data != null ? data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS) : null;
        if (said != null && !said.isEmpty() && heard != null) heard.on(said.get(0));
    }

    private void openPlaces() {
        FrameLayout s = openSheet("Where to?");
        field(s, "Address or place", "Go", to -> {
            List<String> l = new ArrayList<>();
            l.add(to);
            for (String old : prefs().getString("places", "").split("\n")) if (!old.isEmpty() && !old.equalsIgnoreCase(to) && l.size() < 8) l.add(old);
            prefs().edit().putString("places", TextUtils.join("\n", l)).apply();
            drive(Apps.directions(this, to));
        });
        int w = s.getLayoutParams().width, h = s.getLayoutParams().height, x = px(28), y = px(170), ph = px(54);
        String[] names = {"Home", "Work", "Fuel", "Parking", "Food"};
        int[] icons = {R.drawable.ic_home, R.drawable.ic_work, R.drawable.ic_pump, R.drawable.ic_park, R.drawable.ic_search};
        String[] find = {null, null, "fuel station", "parking", "restaurant"};
        for (int i = 0; i < names.length; i++) {
            int n = i, pw = pill(s, names[i], icons[i], x, y, ph, () -> { if (find[n] == null) openPlace(names[n]); else drive(Apps.nearby(this, find[n])); });
            if (x + pw > w - px(28) && x > px(28)) { // Did not fit on this line: once more on the next.
                s.removeViewAt(s.getChildCount() - 1);
                x = px(28);
                y += ph + px(10);
                i--;
                continue;
            }
            x += pw + px(10);
        }
        y += ph + px(12);
        FrameLayout list = list(s, y, h - y);
        rowY = 0;
        for (String to : prefs().getString("places", "").split("\n")) if (!to.isEmpty()) row(list, to, null, "", () -> drive(Apps.directions(this, to)));
        list.setMinimumHeight(rowY);
    }

    private void askPlace(String name) {
        FrameLayout s = openSheet("Where is " + name.toLowerCase(Locale.ROOT) + "?");
        Apps.Ready<String> save = to -> { prefs().edit().putString("place " + name, to).apply(); closeSheet(); say(name + " saved. Change it in Settings"); };
        EditText e = field(s, "Type the address", "Save", save);
        FrameLayout list = list(s, px(176), s.getLayoutParams().height - px(176));
        rowY = 0;
        row(list, "The car is there now", "Save this spot", "", () -> {
            Location l = DriveService.place;
            if (l == null || SystemClock.elapsedRealtimeNanos() - l.getElapsedRealtimeNanos() > 60_000_000_000L) say("No GPS signal here. Try again outside");
            else save.on(String.format(Locale.ROOT, "%.6f,%.6f", l.getLatitude(), l.getLongitude()));
        });
        e.requestFocus();
        e.postDelayed(() -> keyboard(e, true), 250);
    }

    // ---- Settings, which is also the first thing a new user sees ----
    int rowY;

    FrameLayout list(FrameLayout s, int y, int h) {
        ScrollView v = new ScrollView(this);
        v.setTag("list");
        v.setVerticalFadingEdgeEnabled(true);
        v.setFadingEdgeLength(px(28));
        FrameLayout in = new FrameLayout(this);
        v.addView(in);
        at(s, v, 0, y, s.getLayoutParams().width, h);
        return in;
    }

    void row(FrameLayout in, String title, String sub, String value, Runnable tap) {
        int w = sheet.getLayoutParams().width, m = px(28), h = px(sub == null ? 66 : 84), vw = value.isEmpty() ? 0 : px(190);
        if (rowY > 0) { View line = new View(this); line.setBackgroundColor(k.line); at(in, line, m, rowY, w - 2 * m, Math.max(1, px(1.5f))); }
        FrameLayout b = button(in, title + (value.isEmpty() ? "" : ", " + value), Color.TRANSPARENT, 20, px(10), rowY, w - px(20), h, tap);
        text(b, title, 22, Look.bold, k.ink, Gravity.START, px(18), sub == null ? 0 : px(14), w - px(56) - vw, sub == null ? h : px(30));
        if (sub != null) text(b, sub, 17, Look.medium, k.soft, Gravity.START, px(18), px(45), w - px(56) - vw, px(26));
        if (vw > 0) {
            boolean todo = value.equals("Allow") || value.equals("Choose") || value.equals("Set");
            TextView t = text(b, value, 18, Look.bold, todo ? k.pillInk : k.ink, todo ? Gravity.CENTER : Gravity.END, w - px(20) - px(18) - (todo ? px(110) : vw), (h - px(44)) / 2, todo ? px(110) : vw, px(44));
            if (todo) t.setBackground(k.round(k.pill, 22));
        }
        rowY += h;
    }

    private void allowLocation() {
        if (Build.VERSION.SDK_INT < 23) return;
        asked = SystemClock.elapsedRealtime();
        requestPermissions(new String[] {Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, LOCATION);
    }

    private void toggle(String key, boolean usual) { prefs().edit().putBoolean(key, !prefs().getBoolean(key, usual)).apply(); rebuild(); }

    private static String onOff(boolean on) { return on ? "On" : "Off"; }

    void openSettings() {
        ScrollView old = "Settings".equals(sheetName) && sheet != null ? sheet.findViewWithTag("list") : null;
        int scrolled = old == null ? 0 : old.getScrollY();
        FrameLayout s = openSheet("Settings"), l = list(s, px(84), s.getLayoutParams().height - px(84));
        ResolveInfo home = getPackageManager().resolveActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY);
        boolean isHome = home != null && home.activityInfo.packageName.equals(getPackageName());
        rowY = 0;
        row(l, "Location", "For the map, speed, distance and weather", DriveService.allowed(this) ? "On" : "Allow", () -> { if (!DriveService.allowed(this)) allowLocation(); });
        row(l, "Now playing", "Needs notification access. No notification is read", media.allowed ? "On" : "Allow", this::allowMedia);
        row(l, "Home screen", "Open CarDash when the display starts", isHome ? "On" : "Choose", () -> { if (!go(new Intent(Settings.ACTION_HOME_SETTINGS)) && !go(new Intent(Settings.ACTION_SETTINGS))) say("Press the home button and choose CarDash"); });
        row(l, "Look", "Automatic is light by day and dark by night", new String[] {"Automatic", "Light", "Dark"}[prefs().getInt("look", 0)], () -> { prefs().edit().putInt("look", (prefs().getInt("look", 0) + 1) % 3).apply(); rebuild(); });
        row(l, Auto.NAME, "Maps, music and calls from an Android phone", Auto.on(this) ? "On" : "Set up", sheets::auto);
        int car = prefs().getInt("car shape", 0);
        row(l, "Your car", "Shape and colour, or your own picture", car == CarArt.OWN ? "Your picture" : car == CarArt.NONE ? "Hidden" : CarArt.COLOUR[prefs().getInt("car colour", 1)] + " " + CarArt.SHAPE[car], sheets::car);
        row(l, "Welcome voice", "Plays once when the car starts", new String[] {"Off", "Spoken", "Your recording"}[Welcome.choice(this)], sheets::voice);
        row(l, "Colour", "For the music card", Look.THEME[prefs().getInt("theme", 0) % Look.THEME.length], () -> { prefs().edit().putInt("theme", (prefs().getInt("theme", 0) + 1) % Look.THEME.length).apply(); rebuild(); });
        row(l, "Floating bar", "Home and music buttons over maps and other apps", !FloatBar.allowed(this) ? "Allow" : onOff(prefs().getBoolean("float", true)), () -> {
            if (FloatBar.allowed(this)) toggle("float", true);
            else if (!go(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.fromParts("package", getPackageName(), null)))) say("This display's settings have no page for this");
        });
        row(l, "YouTube apps", "Use Morphe's apps instead of the web pages", "Open", sheets::youtube);
        row(l, "Music at start", "Goes on playing when the car starts", onOff(prefs().getBoolean("resume", false)), () -> toggle("resume", false));
        row(l, "Street map", "Loads the area around the car from OpenStreetMap", onOff(prefs().getBoolean("map", true)), () -> toggle("map", true));
        row(l, "Video lock", "Video apps don't open from here while driving", onOff(prefs().getBoolean("lock", true)), () -> toggle("lock", true));
        int limit = prefs().getInt("limit", 0);
        row(l, "Speed warning", "The speed turns red above this", limit == 0 ? "Off" : limit + " " + Logic.speedUnit(), () -> {
            int i = 0;
            while (i < LIMITS.length - 1 && LIMITS[i] != limit) i++;
            prefs().edit().putInt("limit", LIMITS[(i + 1) % LIMITS.length]).apply();
            openSettings();
        });
        row(l, "Warning sound", "One beep when you pass that speed", onOff(prefs().getBoolean("beep", false)), () -> toggle("beep", false));
        row(l, "Units", "For distance, speed and temperature", Logic.UNITS[Logic.units], () -> {
            Logic.units = (Logic.units + 1) % Logic.UNITS.length;
            prefs().edit().putInt("units", Logic.units).remove("limit").apply();
            weather = Weather.saved(this);
            rebuild();
        });
        for (String p : new String[] {"Home", "Work"}) row(l, p + " address", prefs().getString("place " + p, "Not set"), prefs().contains("place " + p) ? "Change" : "Set", () -> askPlace(p));
        String maps = Apps.maps(this);
        Apps.App app = maps == null ? null : Apps.find(apps, maps);
        row(l, "Maps app", "Used for directions and nearby places", app == null ? "Choose" : app.name, this::openMapsPicker);
        row(l, "Hidden apps", "Hold an app to hide it, or to keep it in the dock", showHidden ? "Shown" : "Hidden", () -> { showHidden = !showHidden; rebuild(); });
        row(l, "Update CarDash", "Version " + version() + (Install.CAN_UPDATE ? ". Gets the newest from its release page" : ". This copy has no release page to update from"), sheets.updateValue(), () -> { if (Install.CAN_UPDATE) Install.start(this, getPackageName()); });
        row(l, "About and privacy", "What leaves this display, and credits", "Open", this::openAbout);
        l.setMinimumHeight(rowY);
        ScrollView v = s.findViewWithTag("list");
        if (scrolled > 0) v.post(() -> v.scrollTo(0, scrolled));
    }

    private void openMapsPicker() {
        FrameLayout s = openSheet("Maps app"), l = list(s, px(84), s.getLayoutParams().height - px(84));
        Set<String> can = new java.util.HashSet<>();
        for (ResolveInfo r : getPackageManager().queryIntentActivities(new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=x")), PackageManager.MATCH_DEFAULT_ONLY)) can.add(r.activityInfo.packageName);
        rowY = 0;
        for (Apps.App a : apps) if (can.contains(a.pkg())) row(l, a.name, null, "", () -> { prefs().edit().putString("maps", a.pkg()).apply(); openSettings(); });
        if (rowY == 0) row(l, "No maps app found", "Install one, such as Google Maps or Organic Maps", "", this::openSettings);
        l.setMinimumHeight(rowY);
    }

    private String version() { try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (PackageManager.NameNotFoundException e) { return ""; } }

    private void openAbout() {
        FrameLayout s = openSheet("About and privacy"), l = list(s, px(84), s.getLayoutParams().height - px(84));
        TextView t = text(l, TextUtils.join("\n\n", new String[] {
            "CarDash has no account, no ads and no tracking. Trips, places and settings stay on this display.",
            "For weather, your position to about 1 km goes to Open-Meteo.com.",
            "For the street map, the area around the car is requested from OpenStreetMap.org. You can switch the map off.",
            "Places you search for open in your maps app, which then knows where you go.",
            "YouTube opens its own website, which sees what any browser would show it.",
            "Only Update and Install download apps, when you tap them. Open Headunit, by Andr\u00e9 Rinas (AGPL-3.0), is a separate app that shows Android Auto. Google made or approved neither app.",
            "Notification access is used only to see and control what is playing.",
            "Speed comes from GPS. Trust your car's own speedometer.",
            "Map \u00a9 OpenStreetMap contributors. Weather and air quality by Open-Meteo.com, CC BY 4.0. Parts from Car Home by Tanmay Pandey, MIT. Outfit font, OFL.",
        }), 20, Look.medium, k.ink, Gravity.START, px(28), px(4), s.getLayoutParams().width - px(56), ViewGroup.LayoutParams.WRAP_CONTENT);
        t.getLayoutParams().height = ViewGroup.LayoutParams.WRAP_CONTENT;
        t.setSingleLine(false);
        t.setEllipsize(null);
        t.setPadding(0, 0, 0, px(24));
    }

    // ---- Small drawings ----
    static final class CarView extends View {
        private final CarArt art;

        CarView(Context c, CarArt art) { super(c); this.art = art; }

        @Override protected void onDraw(Canvas c) { float s = getWidth() / 236f; c.scale(s, s); art.draw(c, 0, 0, 255); }
    }

    /** The dots that say which page this is. */
    private static final class LinearDots extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Look k;
        private int count, at;
        LinearDots(Context c, Look k) { super(c); this.k = k; }
        void set(int count, int at) { this.count = count; this.at = at; setVisibility(at == 0 ? INVISIBLE : VISIBLE); invalidate(); }
        @Override protected void onDraw(Canvas c) {
            float step = k.u * 18, x = getWidth() / 2f - step * (count - 1) / 2;
            for (int i = 0; i < count; i++) { p.setColor(i == at ? k.ink : k.soft); p.setAlpha(i == at ? 255 : 90); c.drawCircle(x + i * step, getHeight() / 2f, k.u * 4.5f, p); }
        }
    }

    /** How far the song is. */
    private static final class Bar extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float at = -1;
        Bar(Context c, Look k) { super(c); }
        void set(float to) { if (Math.abs(to - at) * Math.max(1, getWidth()) < 1 && at >= 0 == to >= 0) return; at = to; invalidate(); }
        @Override protected void onDraw(Canvas c) {
            float h = getHeight(), r = h / 2;
            p.setColor(0x33FFFFFF);
            c.drawRoundRect(0, 0, getWidth(), h, r, r, p);
            if (at <= 0) return;
            p.setColor(Color.WHITE);
            c.drawRoundRect(0, 0, Math.max(h, getWidth() * at), h, r, r, p);
        }
    }
}
