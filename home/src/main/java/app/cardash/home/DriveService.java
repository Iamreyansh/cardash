package app.cardash.home;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;

/** Follows speed, place and distance by GPS while the car is on, whichever app is in front. Based on Car Home (MIT). */
public class DriveService extends Service implements LocationListener {
    static final Logic.Trip trip = new Logic.Trip();
    static Logic.DriveLog log;
    /** km/h, or -1 without a satellite signal. */
    static double kmh = -1;
    static Location place;
    static Runnable onChange;
    private long noted;
    /** Fastest on this trip, km/h. */
    static double top;
    private static boolean over;

    private final Handler main = new Handler(Looper.getMainLooper());
    private long lastFix, lastSave;
    private boolean listening;

    static Logic.DriveLog log(Context c) {
        if (log == null) log = Logic.DriveLog.parse(Store.prefs(c).getString("km", ""));
        return log;
    }

    static boolean allowed(Context c) { return c.checkPermission(Manifest.permission.ACCESS_FINE_LOCATION, android.os.Process.myPid(), android.os.Process.myUid()) == PackageManager.PERMISSION_GRANTED; }

    /** The car is moving right now. */
    static boolean moving() { return trip.mode == Logic.Trip.DRIVE && kmh > 8; }

    /** Newer Android allows this only with the location permission, and only from the screen in front. */
    static void start(Context c) {
        if (!allowed(c)) return;
        Intent i = new Intent(c, DriveService.class);
        try { if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i); } catch (RuntimeException e) { /* Tried again the next time the home screen shows. */ }
    }

    @SuppressWarnings("deprecation")
    @Override public void onCreate() {
        super.onCreate();
        log(this);
        Notification.Builder n;
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel("drive", "Trip and speed", NotificationManager.IMPORTANCE_MIN));
            n = new Notification.Builder(this, "drive");
        } else {
            n = new Notification.Builder(this).setPriority(Notification.PRIORITY_MIN);
        }
        try {
            startForeground(1, n.setSmallIcon(R.drawable.ic_maps).setContentTitle("Following your trip").build());
        } catch (RuntimeException e) { // Android restarted it in the background, which newer versions refuse.
            stopSelf();
            return;
        }
        main.post(tick);
    }

    @Override public int onStartCommand(Intent i, int flags, int id) { listen(); return START_STICKY; }

    /** Closed from the recent apps list: stop using GPS. */
    @Override public void onTaskRemoved(Intent i) { save(); stopSelf(); }

    @Override public void onDestroy() {
        main.removeCallbacks(tick);
        ((LocationManager) getSystemService(LOCATION_SERVICE)).removeUpdates(this);
        kmh = -1;
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent i) { return null; }

    private void listen() {
        if (listening || !allowed(this)) return;
        try {
            ((LocationManager) getSystemService(LOCATION_SERVICE)).requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, this);
            listening = true;
        } catch (SecurityException | IllegalArgumentException e) { /* No GPS in this display. */ }
    }

    /** Notices a lost signal, and saves now and then because the power goes without warning. */
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            long t = SystemClock.elapsedRealtime();
            if (t - lastFix > 5000 && (kmh >= 0 || trip.mode == Logic.Trip.DRIVE)) {
                kmh = -1;
                if (trip.update(t, -1, 0)) { if (trip.mode == Logic.Trip.PARKED && place != null) parked(place); save(); }
                changed();
            }
            if (t - lastSave > 30000) save();
            main.postDelayed(this, 2000);
        }
    };

    @Override public void onLocationChanged(Location l) {
        long t = SystemClock.elapsedRealtime();
        Store.satelliteTime(l.getTime());
        if (t - noted > 60000) { noted = t; Store.alive(this); }
        double km = 0, v = l.hasSpeed() ? l.getSpeed() : 0, was = kmh;
        if (place != null && lastFix != 0) {
            double s = (l.getElapsedRealtimeNanos() - place.getElapsedRealtimeNanos()) / 1e9;
            v = Logic.speed(l.hasSpeed(), l.getSpeed(), s, place.distanceTo(l), l.getAccuracy());
            km = Logic.kmBetween(s, place.distanceTo(l), l.hasSpeed() || v > 0, v, l.getAccuracy());
        }
        place = l;
        lastFix = t;
        kmh = v * 3.6;
        if (km > 0) log.add(l.getTime(), km);
        double before = trip.km;
        boolean change = trip.update(t, kmh, km);
        if (trip.km < before) top = 0; // A new trip began.
        if (trip.mode == Logic.Trip.DRIVE) top = Math.max(top, Math.min(was, kmh)); // One wild report is not a top speed.
        if (change) { if (trip.mode == Logic.Trip.PARKED) parked(l); save(); }
        warn();
        changed();
    }

    /** Remembers the place, and the trip that ended there. Driving on within ten minutes continues the same trip, so it replaces its line. */
    private void parked(Location l) {
        android.content.SharedPreferences p = Store.prefs(this);
        long start = Store.now() - trip.minutes() * 60000;
        StringBuilder b = new StringBuilder(String.format(java.util.Locale.ROOT, "%d %.2f %d %.0f", start, trip.km, trip.minutes(), top));
        int n = 0;
        for (String old : p.getString("trips", "").split("\n")) {
            if (old.isEmpty() || ++n > 40) continue;
            if (n == 1 && Math.abs(Long.parseLong(old.substring(0, old.indexOf(' '))) - start) < 150000) continue;
            b.append('\n').append(old);
        }
        android.content.SharedPreferences.Editor e = p.edit().putString("parked", String.format(java.util.Locale.ROOT, "%.6f,%.6f", l.getLatitude(), l.getLongitude())).putLong("parked at", Store.now());
        if (trip.km >= .3) e.putString("trips", b.toString());
        e.apply();
    }

    /** One short beep when the limit is passed, not a constant one. */
    private void warn() {
        int limit = Store.prefs(this).getInt("limit", 0);
        double v = Logic.dist(kmh);
        if (limit == 0 || v < limit - 3) { over = false; return; }
        if (v <= limit || over) return;
        over = true;
        if (!Store.prefs(this).getBoolean("beep", false)) return;
        try {
            android.media.ToneGenerator g = new android.media.ToneGenerator(android.media.AudioManager.STREAM_MUSIC, 80);
            g.startTone(android.media.ToneGenerator.TONE_PROP_BEEP2, 300);
            main.postDelayed(g::release, 600);
        } catch (RuntimeException e) { /* No sound free just now. */ }
    }

    private String saved = "";

    /** Writes only when something changed: the storage in cheap displays wears out. */
    private void save() {
        lastSave = SystemClock.elapsedRealtime();
        log.forgetBefore(Store.now() - 8 * 86400000L);
        String now = log.save();
        if (now.equals(saved)) return;
        saved = now;
        android.content.SharedPreferences.Editor e = Store.prefs(this).edit().putString("km", now);
        if (place != null) e.putFloat("lat", (float) place.getLatitude()).putFloat("lon", (float) place.getLongitude());
        e.apply();
    }

    private static void changed() { if (onChange != null) onChange.run(); }

    @Override public void onStatusChanged(String p, int s, Bundle b) {}
    @Override public void onProviderEnabled(String p) {}
    @Override public void onProviderDisabled(String p) { kmh = -1; }
}
