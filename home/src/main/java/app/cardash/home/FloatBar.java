package app.cardash.home;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.os.Build;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;

/** A small bar over maps and other apps: home, and the music. Drag it anywhere. */
@SuppressLint("StaticFieldLeak") // Holds the application, never a screen.
final class FloatBar {
    private static FloatBar shown;

    private final Context c;
    private final WindowManager windows;
    private final FrameLayout view;
    private final WindowManager.LayoutParams at;
    private final Media media;
    private ImageView play;

    static boolean allowed(Context c) { return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(c); }

    static void show(Context any, Look k) {
        if (shown != null || !Store.prefs(any).getBoolean("float", true) || !allowed(any)) return;
        FloatBar b = new FloatBar(any.getApplicationContext(), k);
        try { b.windows.addView(b.view, b.at); } catch (RuntimeException e) { return; } // This display forbids it after all.
        shown = b;
        b.media.start();
    }

    static void hide() {
        if (shown == null) return;
        FloatBar b = shown;
        shown = null;
        b.media.stop();
        try { b.windows.removeView(b.view); } catch (RuntimeException e) { /* Already gone. */ }
    }

    @SuppressWarnings("deprecation")
    private FloatBar(Context c, Look k) {
        this.c = c;
        windows = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
        media = new Media(c, this::update);
        int s = k.px(56), g = k.px(6), w = s + 2 * g, h = 4 * s + 5 * g;
        view = new Dragged(c);
        view.setBackground(k.round(0xF0121316, 34));
        add(k, "Home", R.drawable.ic_home, Look.ROUTE, 0, s, g, () -> c.startActivity(new Intent(c, HomeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)));
        add(k, "Previous song", R.drawable.ic_prev, 0x26FFFFFF, 1, s, g, () -> media.press(KeyEvent.KEYCODE_MEDIA_PREVIOUS));
        play = add(k, "Play or pause", R.drawable.ic_play, 0x26FFFFFF, 2, s, g, () -> media.press(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));
        add(k, "Next song", R.drawable.ic_next, 0x26FFFFFF, 3, s, g, () -> media.press(KeyEvent.KEYCODE_MEDIA_NEXT));
        DisplayMetrics m = c.getResources().getDisplayMetrics();
        at = new WindowManager.LayoutParams(w, h, Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY : WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT);
        at.gravity = Gravity.TOP | Gravity.LEFT;
        at.x = Math.min(m.widthPixels - w, Store.prefs(c).getInt("float x", m.widthPixels - w - k.px(12)));
        at.y = Math.min(Math.max(0, m.heightPixels - h), Store.prefs(c).getInt("float y", (m.heightPixels - h) / 2));
    }

    private ImageView add(Look k, String label, int icon, int back, int n, int s, int g, Runnable tap) {
        FrameLayout b = new FrameLayout(c);
        b.setBackground(k.touch(back, 28));
        b.setContentDescription(label);
        b.setOnClickListener(v -> tap.run());
        ImageView i = new ImageView(c);
        i.setImageResource(icon);
        i.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        b.addView(i, new FrameLayout.LayoutParams(s * 46 / 100, s * 46 / 100, Gravity.CENTER));
        FrameLayout.LayoutParams l = new FrameLayout.LayoutParams(s, s);
        l.leftMargin = g;
        l.topMargin = g + n * (s + g);
        view.addView(b, l);
        return i;
    }

    private void update() { if (play != null) play.setImageResource(Media.playing(media.allowed ? media.current() : null) ? R.drawable.ic_pause : R.drawable.ic_play); }

    /** Lets a finger that moves drag the bar, and one that doesn't press a button. */
    private final class Dragged extends FrameLayout {
        private float x, y;
        private int fromX, fromY;
        private final int slop;

        Dragged(Context c) { super(c); slop = ViewConfiguration.get(c).getScaledTouchSlop(); }

        @Override public boolean onInterceptTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) { x = e.getRawX(); y = e.getRawY(); fromX = at.x; fromY = at.y; }
            return e.getActionMasked() == MotionEvent.ACTION_MOVE && Math.hypot(e.getRawX() - x, e.getRawY() - y) > slop;
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_MOVE) {
                DisplayMetrics m = c.getResources().getDisplayMetrics();
                at.x = Math.max(0, Math.min(m.widthPixels - getWidth(), fromX + Math.round(e.getRawX() - x)));
                at.y = Math.max(0, Math.min(m.heightPixels - getHeight(), fromY + Math.round(e.getRawY() - y)));
                if (shown == FloatBar.this) windows.updateViewLayout(this, at);
            } else if (e.getActionMasked() == MotionEvent.ACTION_UP) {
                Store.prefs(c).edit().putInt("float x", at.x).putInt("float y", at.y).apply();
            }
            return true;
        }
    }
}
