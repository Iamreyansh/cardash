package app.cardash.home;

import android.app.DatePickerDialog;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.media.AudioManager;
import android.net.Uri;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Currency;
import java.util.Date;
import java.util.Locale;
import java.util.Set;

/** The pages behind the cards and CarDash's own icons. Large buttons instead of typing, wherever that is possible. */
final class Sheets {
    private static final String[] CARE = {"Insurance", "Service", "Pollution check", "Road tax"};
    private static final long DAY = 86400000L;

    private final HomeActivity h;

    Sheets(HomeActivity h) { this.h = h; }

    private int px(float u) { return h.px(u); }
    private int width() { return h.sheet.getLayoutParams().width; }
    private int height() { return h.sheet.getLayoutParams().height; }
    private double km() { return DriveService.log(h).total; }
    private static String day(long t) { return new SimpleDateFormat("EEE d MMM", Locale.ENGLISH).format(new Date(t)); }
    private String clock(long t) { return new SimpleDateFormat(android.text.format.DateFormat.is24HourFormat(h) ? "HH:mm" : "h:mm a", Locale.ENGLISH).format(new Date(t)); }

    private static String sign() {
        try { String s = Currency.getInstance(Locale.getDefault()).getSymbol(); return s.length() > 2 ? s + " " : s; } catch (IllegalArgumentException e) { return ""; }
    }

    private static String money(double v) { return sign() + String.format(Locale.getDefault(), "%,.0f", v); }

    /** Three or so figures in a line. */
    private void figures(FrameLayout s, int y, String... f) {
        int n = f.length / 2, m = px(28), w = (width() - 2 * m) / n;
        for (int i = 0; i < n; i++) {
            h.text(s, f[2 * i], 34, Look.bold, h.k.ink, Gravity.START, m + i * w, y, w - px(8), px(44));
            h.text(s, f[2 * i + 1], 17, Look.medium, h.k.soft, Gravity.START, m + i * w, y + px(44), w - px(8), px(26));
        }
    }

    // ---- Fuel ----
    void fuel() {
        FrameLayout s = h.openSheet("Fuel");
        Fuel f = h.fuel;
        boolean any = f.last() != null;
        Calendar first = Calendar.getInstance();
        first.set(Calendar.DAY_OF_MONTH, 1);
        first.set(Calendar.HOUR_OF_DAY, 0);
        figures(s, px(86), any ? h.range() : "--", "range left", any ? String.format(Locale.ROOT, "%.0f L", f.left(km())) : "--", "in the tank", String.format(Locale.ROOT, "%.1f", f.kmpl()), f.measured() ? "km per litre" : "km per litre, set by you", money(f.spentSince(first.getTimeInMillis())), "this month");
        h.pill(s, "Add refuel", R.drawable.ic_plus, px(28), px(172), px(54), this::refuel);
        FrameLayout l = h.list(s, px(240), height() - px(240));
        h.rowY = 0;
        step(l, "Tank size", "Litres when full", f.tank, 5, 200, 1, "%.0f L", v -> { f.tank = v; h.saveFuel(); });
        step(l, "Usual mileage", "Used until two full tanks have been logged", f.usual, 3, 60, .5, "%.1f km/L", v -> { f.usual = v; h.saveFuel(); });
        for (int i = f.fills.size() - 1; i >= Math.max(0, f.fills.size() - 15); i--) {
            Fuel.Fill x = f.fills.get(i);
            boolean last = i == f.fills.size() - 1;
            h.row(l, String.format(Locale.ROOT, "%.1f L", x.litres) + (x.full ? ", full tank" : ""), day(x.time) + ", " + money(x.cost), last ? "Remove" : "", () -> { if (last) { f.undo(); h.saveFuel(); fuel(); } });
        }
        l.setMinimumHeight(h.rowY);
    }

    private interface Value { void set(double v); }

    /** A line with minus and plus. Holding is not needed: the steps are large. */
    private void step(FrameLayout in, String title, String sub, double from, double least, double most, double by, String format, Value to) {
        int y = h.rowY, s = px(56), w = width(), right = w - px(28);
        h.row(in, title, sub, "", () -> { });
        double[] v = {from};
        TextView t = h.text(in, String.format(Locale.ROOT, format, from), 24, Look.bold, h.k.ink, Gravity.CENTER, right - s - px(150), y + px(14), px(150), s);
        for (int d = -1; d <= 1; d += 2) {
            double add = d * by;
            h.round(in, (d < 0 ? "Less, " : "More, ") + title, d < 0 ? R.drawable.ic_minus : R.drawable.ic_plus, h.k.line, h.k.ink, d < 0 ? right - 2 * s - px(150) : right - s, y + px(14), s, () -> {
                v[0] = Math.max(least, Math.min(most, Math.round((v[0] + add) / by) * by));
                t.setText(String.format(Locale.ROOT, format, v[0]));
                to.set(v[0]);
            });
        }
    }

    private void refuel() {
        FrameLayout s = h.openSheet("Add refuel");
        FrameLayout l = h.list(s, px(84), height() - px(84));
        Fuel.Fill last = h.fuel.last();
        boolean india = "INR".equals(currency());
        double[] paid = {last == null ? india ? 1000 : 50 : last.cost}, price = {last == null || last.litres <= 0 ? india ? 100 : 1.8 : last.cost / last.litres};
        boolean[] full = {true};
        h.rowY = 0;
        TextView[] sum = new TextView[1];
        Runnable show = () -> { if (sum[0] != null) sum[0].setText(String.format(Locale.ROOT, "%.1f litres", paid[0] / price[0])); };
        String g = sign().replace("%", "");
        step(l, "Paid", "The amount at the pump", paid[0], india ? 50 : 1, 1e6, india ? 50 : 1, g + "%.0f", v -> { paid[0] = v; show.run(); });
        step(l, "Price", "For one litre", price[0], india ? 10 : .1, 1e5, india ? .5 : .01, g + "%.2f", v -> { price[0] = v; show.run(); });
        int y = h.rowY;
        h.row(l, "Filled to the top?", "Full tanks are what mileage is measured by", "", () -> { });
        TextView t = h.text(l, "Yes", 22, Look.bold, h.k.pillInk, Gravity.CENTER, width() - px(28) - px(110), y + px(17), px(110), px(50));
        t.setBackground(h.k.touch(h.k.pill, 25));
        t.setOnClickListener(v -> { full[0] = !full[0]; t.setText(full[0] ? "Yes" : "No"); t.setTextColor(full[0] ? h.k.pillInk : h.k.ink); t.setBackground(h.k.touch(full[0] ? h.k.pill : h.k.line, 25)); });
        sum[0] = h.text(l, "", 26, Look.bold, h.k.ink, Gravity.START, px(28), h.rowY + px(18), px(300), px(54));
        show.run();
        h.pill(l, "Save", R.drawable.ic_pump, width() - px(28) - px(122), h.rowY + px(18), px(54), () -> { h.fuel.add(Store.now(), paid[0] / price[0], paid[0], km(), full[0]); h.saveFuel(); fuel(); });
        l.setMinimumHeight(h.rowY + px(90));
    }

    private static String currency() { try { return Currency.getInstance(Locale.getDefault()).getCurrencyCode(); } catch (IllegalArgumentException e) { return ""; } }

    // ---- Trips ----
    void trips() {
        FrameLayout s = h.openSheet("Trips");
        Logic.DriveLog log = DriveService.log(h);
        long now = Store.now();
        figures(s, px(86), dist(log.since(now - DAY)), "last 24 hours", dist(log.since(now - 7 * DAY)), "last 7 days", dist(log.total), "since installed");
        FrameLayout l = h.list(s, px(176), height() - px(176));
        h.rowY = 0;
        for (String line : h.prefs().getString("trips", "").split("\n")) {
            String[] p = line.split(" ");
            if (p.length != 4) continue;
            double km = Double.parseDouble(p[1]);
            long min = Long.parseLong(p[2]), at = Long.parseLong(p[0]);
            h.row(l, String.format(Locale.ROOT, "%.1f %s in %d min", Logic.dist(km), Logic.distUnit(), min), day(at) + ", " + clock(at) + ". Average " + Math.round(Logic.dist(km / min * 60)) + ", top " + Math.round(Logic.dist(Double.parseDouble(p[3]))) + " " + Logic.speedUnit(), "", () -> { });
        }
        if (h.rowY == 0) h.row(l, "No trips yet", "They appear here by themselves after a drive", "", () -> { });
        l.setMinimumHeight(h.rowY);
    }

    private static String dist(double km) { return Math.round(Logic.dist(km)) + " " + Logic.distUnit(); }

    // ---- Where the car is ----
    void parked() {
        FrameLayout s = h.openSheet("Parked car");
        String at = h.prefs().getString("parked", null);
        FrameLayout l = h.list(s, px(84), height() - px(84));
        h.rowY = 0;
        if (at != null) {
            long t = h.prefs().getLong("parked at", 0);
            h.row(l, "Parked " + Logic.timer(Math.max(0, Store.now() - t)) + " ago", day(t) + ", " + clock(t), "", () -> { });
            h.row(l, "Show it on the map", "Opens your maps app", "Open", () -> h.drive(new Intent(Intent.ACTION_VIEW, Uri.parse("geo:" + at + "?q=" + at)).setPackage(Apps.maps(h))));
            h.row(l, "Send the place to someone", "A link that opens in any phone", "Share", () -> h.go(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "https://www.google.com/maps/search/?api=1&query=" + at), "Share")));
        }
        h.row(l, "Save this spot now", at == null ? "Also happens by itself when you park" : "Replaces the place above", "Save", () -> {
            Location p = DriveService.place;
            if (p == null) { h.say("No GPS signal here"); return; }
            h.prefs().edit().putString("parked", String.format(Locale.ROOT, "%.6f,%.6f", p.getLatitude(), p.getLongitude())).putLong("parked at", Store.now()).apply();
            parked();
        });
        l.setMinimumHeight(h.rowY);
    }

    // ---- Papers and service ----
    /** The most urgent thing within two weeks, else null. */
    String due() {
        if (!Store.clockSet()) return null;
        String say = null;
        long worst = 15;
        for (String c : CARE) {
            long t = h.prefs().getLong("due " + c, 0), days = days(t);
            if (t != 0 && days < worst) { worst = days; say = c + " " + left(days); }
        }
        return say;
    }

    private static long days(long t) {
        Calendar a = Calendar.getInstance();
        a.setTimeInMillis(Store.now());
        a.set(Calendar.HOUR_OF_DAY, 12);
        return Math.round((t - a.getTimeInMillis()) / (double) DAY);
    }

    private static String left(long d) { return d < 0 ? "overdue" : d == 0 ? "today" : d == 1 ? "tomorrow" : "in " + d + " days"; }

    void care() {
        FrameLayout s = h.openSheet("Reminders"), l = h.list(s, px(84), height() - px(84));
        h.rowY = 0;
        for (String c : CARE) {
            long t = h.prefs().getLong("due " + c, 0);
            h.row(l, c, t == 0 ? "Shown on the dashboard two weeks before" : new SimpleDateFormat("d MMMM yyyy", Locale.ENGLISH).format(new Date(t)) + ", " + left(days(t)), t == 0 ? "Set" : "Change", () -> {
                Calendar d = Calendar.getInstance();
                d.setTimeInMillis(t == 0 ? Store.now() : t);
                DatePickerDialog p = new DatePickerDialog(h, h.k.light ? android.R.style.Theme_Material_Light_Dialog_Alert : android.R.style.Theme_Material_Dialog_Alert, (v, y, m, day) -> {
                    Calendar x = Calendar.getInstance();
                    x.set(y, m, day, 12, 0, 0);
                    h.prefs().edit().putLong("due " + c, x.getTimeInMillis()).apply();
                    care();
                    h.showDrive();
                }, d.get(Calendar.YEAR), d.get(Calendar.MONTH), d.get(Calendar.DAY_OF_MONTH));
                if (t != 0) p.setButton(DatePickerDialog.BUTTON_NEUTRAL, "Remove", (x, y) -> { h.prefs().edit().remove("due " + c).apply(); care(); h.showDrive(); });
                p.show();
            });
        }
        l.setMinimumHeight(h.rowY);
    }

    // ---- Android Auto ----
    String autoValue() {
        return Install.percent(Auto.APP) >= 0 ? Install.percent + "%" : !Apps.present(h, Auto.APP) ? Install.running(h, Auto.APP) ? "Installing" : "Install" : Auto.app(h).equals(Auto.APP) ? "Open" : "Use this";
    }

    String updateValue() {
        if (!Install.CAN_UPDATE) return "";
        int n = Install.percent(h.getPackageName());
        return n == 0 ? "Checking" : n > 0 ? n + "%" : Install.running(h, h.getPackageName()) ? "Installing" : Install.newest ? "Up to date" : "Update";
    }

    void auto() {
        FrameLayout s = h.openSheet(Auto.NAME), l = h.list(s, px(84), height() - px(84));
        boolean ours = Auto.app(h).equals(Auto.APP);
        h.rowY = 0;
        h.row(l, "Open Headunit", "Free app by Andr\u00e9 Rinas, 23 MB from GitHub. Shows your phone here", autoValue(), () -> {
            if (Install.percent(Auto.APP) >= 0) return;
            if (!ours) useForAuto(Auto.APP);
            if (!Apps.present(h, Auto.APP)) { if (ours && dockAuto(true)) auto(); Install.start(h, Auto.APP); }
            else if (ours) h.openAndroidAuto();
        });
        h.row(l, "Use another app", "If this display has one, such as ZLink or AutoKit", ours ? "Choose" : Auto.name(h), this::autoApps);
        h.row(l, "Button in the dock", "Also opens by itself when the phone connects", Auto.on(h) ? "On" : "Off", () -> { if (dockAuto(!Auto.on(h))) auto(); });
        h.row(l, "How to connect", Auto.HELP, "Open", () -> { if (!h.go(new Intent(Intent.ACTION_VIEW, Uri.parse("https://" + Auto.HELP)))) h.say("On your phone, open " + Auto.HELP); });
        l.setMinimumHeight(h.rowY);
    }

    private boolean dockAuto(boolean on) {
        Set<String> pins = Apps.pinned(h);
        if (on && !pins.contains("/auto") && pins.size() >= 3) { h.say("Three apps are kept in the dock already. Take one out first"); return false; }
        if (on) pins.add("/auto"); else pins.remove("/auto");
        h.prefs().edit().putStringSet("pins", pins).apply();
        h.fillDock();
        return true;
    }

    private void useForAuto(String app) {
        h.prefs().edit().putString("auto app", app).apply();
        dockAuto(true);
        auto();
    }

    private void autoApps() {
        FrameLayout s = h.openSheet("Choose an app"), l = h.list(s, px(84), height() - px(84));
        h.rowY = 0;
        for (Apps.App a : h.apps) if (!a.own()) h.row(l, a.name, null, "", () -> useForAuto(a.pkg().equals(Auto.APP) ? Auto.APP : a.id));
        l.setMinimumHeight(h.rowY);
    }

    // ---- Your car ----
    void saveCar(int shape, int colour) {
        h.prefs().edit().putInt("car shape", shape).putInt("car colour", colour).apply();
        h.rebuild(); // Opens this page again.
    }

    void car() {
        FrameLayout s = h.openSheet("Your car"), l = h.list(s, px(84), height() - px(84));
        int shape = h.prefs().getInt("car shape", 0), colour = h.prefs().getInt("car colour", 1), w = width(), m = px(20), third = (w - 2 * m) / 3, step = (w - 2 * m) / 8;
        int cw = Math.min(third - px(24), px(200)), tall = cw * 124 / 236 + px(62);
        for (int i = 0; i < 3; i++) {
            int n = i;
            FrameLayout b = h.button(l, CarArt.SHAPE[i], n == shape ? h.k.line : 0, 24, m + i * third + px(4), 0, third - px(8), tall, () -> saveCar(n, colour));
            HomeActivity.at(b, new HomeActivity.CarView(h, new CarArt(i, colour, null)), (third - px(8) - cw) / 2, px(14), cw, cw * 124 / 236);
            h.text(b, CarArt.SHAPE[i], 18, Look.bold, n == shape ? h.k.ink : h.k.soft, Gravity.CENTER, 0, tall - px(40), third - px(8), px(30));
        }
        int dot = Math.min(px(46), step - px(10));
        for (int i = 0; i < 8; i++) {
            int n = i;
            boolean on = shape >= 0 && n == colour;
            FrameLayout b = h.button(l, CarArt.COLOUR[i], on ? h.k.line : 0, 20, m + i * step + px(2), tall + px(10), step - px(4), dot + px(46), () -> saveCar(Math.max(0, shape), n));
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(CarArt.PAINT[i]);
            g.setStroke(px(2), h.k.soft);
            HomeActivity.at(b, new View(h), (step - px(4) - dot) / 2, px(8), dot, dot).setBackground(g);
            h.text(b, CarArt.COLOUR[i], 14, Look.bold, on ? h.k.ink : h.k.soft, Gravity.CENTER, 0, dot + px(14), step - px(4), px(24));
        }
        int from = tall + dot + px(66);
        FrameLayout more = HomeActivity.at(l, new FrameLayout(h), 0, from, w, px(170));
        h.rowY = 0;
        h.row(more, "Use your own picture", "One with a clear background looks best", shape == CarArt.OWN ? "Change" : "Choose", () -> h.pick(true));
        h.row(more, "Show the car", "On the trip card", shape == CarArt.NONE ? "Off" : "On", () -> saveCar(shape == CarArt.NONE ? 0 : CarArt.NONE, colour));
        l.setMinimumHeight(from + h.rowY);
    }

    // ---- Welcome voice ----
    void voice() {
        FrameLayout s = h.openSheet("Welcome voice"), l = h.list(s, px(84), height() - px(84));
        int now = Welcome.choice(h);
        h.rowY = 0;
        h.row(l, "Off", "No greeting when the car starts", now == Welcome.OFF ? "In use" : "", () -> saveVoice(Welcome.OFF));
        h.row(l, "Spoken by this display", "\u201cWelcome aboard. All systems are ready.\u201d", now == Welcome.SPOKEN ? "In use" : "", () -> saveVoice(Welcome.SPOKEN));
        h.row(l, "Your own recording", "A short sound file, under 5 MB", now == Welcome.OWN ? "In use" : "Choose", () -> h.pick(false));
        l.setMinimumHeight(h.rowY);
    }

    void saveVoice(int choice) {
        h.prefs().edit().putInt("voice", choice).apply();
        voice();
        if (choice != Welcome.OFF) Welcome.play(h.getApplicationContext(), () -> h.say(choice == Welcome.OWN ? "This display can't play that file" : "This display has no voice installed. Use your own recording"));
    }

    // ---- YouTube ----
    void youtube() {
        FrameLayout s = h.openSheet("YouTube apps"), l = h.list(s, px(84), height() - px(84));
        h.rowY = 0;
        app(l, "microG", "Lets the two apps below sign in", Apps.MICROG);
        app(l, "YouTube by Morphe", "Takes the place of YouTube web", Apps.MORPHE_VIDEO);
        app(l, "YT Music by Morphe", "Takes the place of YT Music web", Apps.MORPHE_MUSIC);
        h.row(l, "Morphe's website", "Not part of CarDash. You make and install these apps yourself", "Open", () -> { if (!h.go(new Intent(Intent.ACTION_VIEW, Uri.parse("https://morphe.software")))) h.say("No browser on this display. Visit morphe.software on your phone"); });
        l.setMinimumHeight(h.rowY);
    }

    private void app(FrameLayout l, String title, String sub, String pkg) { h.row(l, title, sub, Apps.present(h, pkg) ? "Installed" : "Not installed", () -> { }); }

    // ---- Controls ----
    void controls() {
        FrameLayout s = h.openSheet("Controls"), l = h.list(s, px(84), height() - px(84));
        h.rowY = 0;
        AudioManager a = h.audio();
        step(l, "Volume", "For music and maps", a.getStreamVolume(AudioManager.STREAM_MUSIC), 0, a.getStreamMaxVolume(AudioManager.STREAM_MUSIC), 1, "%.0f", v -> { try { a.setStreamVolume(AudioManager.STREAM_MUSIC, (int) v, 0); } catch (RuntimeException e) { h.say("This display doesn't let apps change the volume"); } });
        open(l, "Bluetooth", "Phone calls and music", Settings.ACTION_BLUETOOTH_SETTINGS);
        open(l, "Wi-Fi", "Your phone's hotspot, for example", Settings.ACTION_WIFI_SETTINGS);
        open(l, "Screen", "Brightness and sleep", Settings.ACTION_DISPLAY_SETTINGS);
        open(l, "Sound", "Volumes for calls and alerts", Settings.ACTION_SOUND_SETTINGS);
        open(l, "Display settings", "Everything else", Settings.ACTION_SETTINGS);
        l.setMinimumHeight(h.rowY);
    }

    private void open(FrameLayout l, String title, String sub, String page) { h.row(l, title, sub, "Open", () -> { if (!h.go(new Intent(page)) && !h.go(new Intent(Settings.ACTION_SETTINGS))) h.say("This display hides that page"); }); }

    // ---- The next hours ----
    void weather(Weather w) {
        FrameLayout s = h.openSheet("Next hours");
        int n = w.hours.length, m = px(14), top = px(110), tall = Math.min(px(300), height() - top - px(50));
        for (int i = 0; i < n; i++) {
            int cw = (width() - 2 * m) / n, x = m + i * cw;
            h.text(s, w.hours[i][0], 19, Look.medium, h.k.soft, Gravity.CENTER, x, top, cw, px(28));
            h.icon(s, HomeActivity.weatherIcon(w.hours[i][1]), h.k.ink, x + (cw - px(50)) / 2, top + tall / 4, px(50));
            h.text(s, w.hours[i][2], 34, Look.bold, h.k.ink, Gravity.CENTER, x, top + tall * 11 / 20, cw, px(44));
            h.text(s, w.hours[i][3], 16, Look.medium, h.k.soft, Gravity.CENTER, x, top + tall * 3 / 4, cw, px(26));
        }
        h.text(s, "Weather and air quality from Open-Meteo.com", 15, Look.medium, h.k.soft, Gravity.START, px(28), height() - px(42), width() - px(56), px(26));
    }

    // ---- Holding an app ----
    void app(Apps.App a) {
        FrameLayout s = h.openSheet(a.name), l = h.list(s, px(84), height() - px(84));
        h.rowY = 0;
        Set<String> pins = Apps.pinned(h);
        boolean in = pins.contains(a.id);
        h.row(l, in ? "Take out of the dock" : "Keep in the dock", "The dock holds three. Free places show the last opened apps", "", () -> {
            if (!in && pins.size() >= 3) { h.say("Three apps are kept already. Take one out first"); return; }
            if (in) pins.remove(a.id); else pins.add(a.id);
            h.prefs().edit().putStringSet("pins", pins).apply();
            h.closeSheet();
            h.fillDock();
        });
        h.row(l, a.hidden ? "Show it again" : "Hide this app", "Settings can show hidden apps", "", () -> { h.closeSheet(); h.hide(a); });
        if (!a.own()) h.row(l, "App info", "To stop or uninstall it", "", () -> h.go(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", a.pkg(), null))));
        l.setMinimumHeight(h.rowY);
    }
}
