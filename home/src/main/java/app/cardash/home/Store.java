package app.cardash.home;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;

/** Saved settings, and a clock that can be trusted: many car displays forget the time until they are online. Clock idea from Car Home (MIT). */
final class Store {
    private static final long BUILT = 1_790_000_000_000L;
    private static long gpsOffset;

    private Store() {}

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("cardash", Context.MODE_PRIVATE); }

    static void satelliteTime(long utc) { if (utc > BUILT) gpsOffset = utc - SystemClock.elapsedRealtime(); }

    /** The display's own clock, unless satellites say it is on the wrong day. */
    static long now() {
        long own = System.currentTimeMillis(), gps = gpsOffset + SystemClock.elapsedRealtime();
        return gpsOffset != 0 && Math.abs(gps - own) > 86400000L ? gps : own;
    }

    /** Remembers that the car was on, to tell a short stop from a new drive. */
    static void alive(Context c) {
        SharedPreferences.Editor e = prefs(c).edit().putLong("up", SystemClock.elapsedRealtime());
        if (clockSet()) e.putLong("alive", now());
        e.apply();
    }

    static boolean clockSet() { return now() >= BUILT; }
}
