package app.cardash.home;

import android.annotation.SuppressLint;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Build;

/**
 * Android Auto, from Car Home (MIT). A separate free app, Open Headunit, shows the phone's screen. CarDash fetches it if the driver asks,
 * opens it, and hears from it when a phone connects. None of its code is in here.
 */
final class Auto {
    static final String NAME = "Android Auto", APP = "com.andrerinas.headunitrevived", HELP = "github.com/andreknieriem/open-headunit";
    /** The release this was checked with, 4.2.2. Raise all three together: it looks for newer ones only when asked in its own settings. */
    static final String FILE = "https://github.com/andreknieriem/open-headunit/releases/download/v.4.2.2/com.andrerinas.headunitrevived_4.2.2.apk";
    static final String SHA256 = "fef1e643cdc6a820cb848b2987bed7d67d1f9ba95a42a5e226f467161357a810";
    static final int SIZE = 23210189;

    /** A phone is connected. */
    static boolean live;
    /** A phone has just connected and its screen has not opened yet. */
    static boolean waiting;
    /** Runs on the main thread after any of these or Install changed. Set by the home screen that is in front. */
    static Runnable onChange;

    private Auto() {}

    /** Its button is in the dock, and a phone that connects opens by itself. */
    static boolean on(Context c) { return Apps.pinned(c).contains("/auto"); }

    /** The app behind the button: the icon the driver chose, else Open Headunit. */
    static String app(Context c) {
        String chosen = Store.prefs(c).getString("auto app", APP);
        if (chosen.equals(APP)) return APP;
        try { c.getPackageManager().getActivityInfo(ComponentName.unflattenFromString(chosen), 0); return chosen; } catch (PackageManager.NameNotFoundException e) { return APP; }
    }

    static String name(Context c) {
        String app = app(c);
        if (app.equals(APP)) return NAME;
        PackageManager pm = c.getPackageManager();
        try { return pm.getActivityInfo(ComponentName.unflattenFromString(app), 0).loadLabel(pm).toString(); } catch (PackageManager.NameNotFoundException e) { return NAME; }
    }

    /** Opens that app. Null without Open Headunit. */
    static Intent open(Context c) {
        String app = app(c);
        return app.equals(APP) ? c.getPackageManager().getLaunchIntentForPackage(APP) : new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(ComponentName.unflattenFromString(app)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
    }

    /** The phone's screen, as Open Headunit's own notification opens it. With no phone it goes to its main screen. */
    static Intent screen() { return new Intent().setClassName(APP, "com.andrerinas.openheadunit.aap.AapProjectionActivity"); }

    static void changed() { if (onChange != null) onChange.run(); }

    // ---- Is a phone connected? ----
    @SuppressLint("UnspecifiedRegisterReceiverFlag") // Given where it exists, from Android 13.
    static void listen(Context c) {
        IntentFilter f = new IntentFilter(APP + ".SESSION_STATE");
        if (Build.VERSION.SDK_INT >= 33) c.registerReceiver(phone, f, Context.RECEIVER_EXPORTED); else c.registerReceiver(phone, f);
    }

    static void stop(Context c) { c.unregisterReceiver(phone); }

    /** Open Headunit tells every app. Another app could pretend to be it, so this may only ever open Open Headunit. */
    private static final BroadcastReceiver phone = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            String state;
            try { state = i.getStringExtra("state"); } catch (RuntimeException e) { return; }
            waiting = "connected".equals(state);
            live = waiting || "projecting".equals(state);
            changed();
        }
    };

    /** Open Headunit says nothing if Android stops it by force, so it is asked. Only while a phone was last heard of: asking would start it. */
    static void check(Context c) {
        if (!live) return;
        Intent ask = new Intent("com.andrerinas.openheadunit.ACTION_QUERY_STATE").setClassName(APP, "com.andrerinas.openheadunit.automation.AutomationReceiver").addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
        c.sendOrderedBroadcast(ask, null, new BroadcastReceiver() {
            @Override public void onReceive(Context x, Intent i) {
                String said = getResultData();
                if (said != null && said.contains("\"connected\":true")) return;
                live = waiting = false;
                changed();
            }
        }, null, 0, null, null);
    }
}
