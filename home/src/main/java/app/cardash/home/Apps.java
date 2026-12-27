package app.cardash.home;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/** The apps on this display, and their icons. Displays differ, so nothing here depends on one maker's apps. */
final class Apps {
    static final class App {
        String name, id;
        boolean hidden, video;
        /** One of CarDash's own pages. */
        boolean own() { return id.startsWith("/"); }
        String pkg() { return id.substring(0, id.indexOf('/')); }
    }

    interface Ready<T> { void on(T t); }

    /** YouTube apps the driver may have made with Morphe, and the sign-in helper they use. CarDash only opens them. */
    static final String MORPHE_VIDEO = "app.morphe.android.youtube", MORPHE_MUSIC = "app.morphe.android.apps.youtube.music", MICROG = "app.morphe.android.gms";
    private static final String GOOGLE_MAPS = "com.google.android.apps.maps";
    private static final String[] MAPS = {GOOGLE_MAPS, "com.google.android.apps.mapslite", "com.waze", "com.mmi.maps", "app.organicmaps", "net.osmand", "net.osmand.plus"};
    private static final String[] MUSIC = {MORPHE_MUSIC, "com.metrolist.music", "com.google.android.apps.youtube.music", "com.spotify.music", "com.jio.media.jiobeats", "com.gaana", "org.oxycblt.auxio", "com.google.android.music"};
    private static final Pattern MUSIC_LIKE = Pattern.compile("music"), PHONE_LIKE = Pattern.compile("dialer|btphone|bluetooth|\\.bt(\\.|$)");
    private static final Pattern VIDEO_LIKE = Pattern.compile("video|movie|netflix|youtube(?!\\.music)|newpipe|smarttube|hotstar|primevideo|avod|videolan|mxtech|kodi|jiocinema|zee5|sonyliv|disney|twitch|tiktok|musically|instagram");

    private static final ExecutorService work = Executors.newSingleThreadExecutor();
    private static final Handler main = new Handler(Looper.getMainLooper());
    /** Small finished icons only. Android's own big ones are dropped as soon as these are drawn. */
    private static final Map<String, Bitmap> icons = new HashMap<>();
    private static int size;

    /** CarDash's own pages, shown first: id, name, picture, colour. */
    private static final Object[][] OWN = {
        {"/yt", "YouTube web", R.drawable.ic_video, 0xFFE5383B}, {"/ytm", "YT Music web", R.drawable.ic_music, 0xFFD6336C}, {"/auto", "Android Auto", R.drawable.ic_car, 0xFF2F9E5B}, {"/fuel", "Fuel", R.drawable.ic_pump, 0xFFF08C2E},
        {"/trips", "Trips", R.drawable.ic_maps, 0xFF2F7BF6}, {"/parked", "Parked car", R.drawable.ic_park, 0xFF5B5BD6}, {"/care", "Reminders", R.drawable.ic_paper, 0xFF1E9E74},
        {"/quick", "Controls", R.drawable.ic_eq, 0xFF43474F}, {"/settings", "CarDash settings", R.drawable.ic_settings, 0xFF6B707A},
    };

    private Apps() {}

    /** Every app with an icon, by name. Slow with many apps, so it answers later, on the main thread. */
    static void load(Context any, Ready<List<App>> ready) {
        Context c = any.getApplicationContext();
        work.execute(() -> {
            PackageManager pm = c.getPackageManager();
            Set<String> hidden = hidden(c);
            List<App> out = new ArrayList<>();
            for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)) {
                if (r.activityInfo.packageName.equals(c.getPackageName())) continue;
                App a = new App();
                a.id = new ComponentName(r.activityInfo.packageName, r.activityInfo.name).flattenToString();
                a.name = String.valueOf(r.loadLabel(pm)).trim();
                a.hidden = hidden.contains(a.id);
                a.video = video(r.activityInfo.packageName, r.activityInfo.applicationInfo);
                out.add(a);
            }
            Collections.sort(out, (a, b) -> a.name.compareToIgnoreCase(b.name));
            int at = 0;
            for (int i = 0; i < OWN.length; i++) {
                App real = i == 0 ? find(out, MORPHE_VIDEO) : i == 1 ? find(out, MORPHE_MUSIC) : null;
                if (real != null) { out.remove(real); out.add(at++, real); continue; } // Better than the web page, so it takes its place.
                App a = new App();
                a.id = (String) OWN[i][0];
                a.name = (String) OWN[i][1];
                a.hidden = hidden.contains(a.id);
                a.video = a.id.equals("/yt");
                out.add(at++, a);
            }
            main.post(() -> ready.on(out));
        });
    }

    static boolean video(String pkg, ApplicationInfo i) {
        return VIDEO_LIKE.matcher(pkg.toLowerCase(Locale.ROOT)).find() || Build.VERSION.SDK_INT >= 26 && i != null && i.category == ApplicationInfo.CATEGORY_VIDEO;
    }

    static boolean present(Context c, String pkg) {
        try { c.getPackageManager().getPackageInfo(pkg, 0); return true; } catch (PackageManager.NameNotFoundException e) { return false; }
    }

    static Set<String> hidden(Context c) { return new HashSet<>(Store.prefs(c).getStringSet("hidden", new HashSet<>())); }

    // ---- Icons ----
    static Bitmap icon(String id) { return icons.get(id); }

    static void iconSize(int px) { if (px != size) { icons.clear(); size = px; } }

    static void forget(String pkg) { for (String id : new ArrayList<>(icons.keySet())) if (id.startsWith(pkg + "/")) icons.remove(id); }

    static void icon(Context any, String id, Ready<Bitmap> ready) {
        Bitmap b = icons.get(id);
        if (b != null) { ready.on(b); return; }
        Context c = any.getApplicationContext();
        int px = size;
        work.execute(() -> {
            Bitmap made;
            try { made = id.startsWith("/") ? own(c, id, px) : draw(c.getPackageManager().getActivityIcon(ComponentName.unflattenFromString(id)), px); } catch (PackageManager.NameNotFoundException | RuntimeException | OutOfMemoryError e) { return; }
            main.post(() -> { if (px == size) { icons.put(id, made); ready.on(made); } });
        });
    }

    private static Bitmap own(Context c, String id, int px) throws PackageManager.NameNotFoundException {
        for (Object[] o : OWN) {
            if (!o[0].equals(id)) continue;
            Bitmap b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
            Canvas on = new Canvas(b);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor((Integer) o[3]);
            on.drawPath(squircle(px), p);
            Drawable d = c.getDrawable((Integer) o[2]).mutate();
            int in = Math.round(px * .24f);
            d.setTint(0xFFFFFFFF);
            d.setBounds(in, in, px - in, px - in);
            d.draw(on);
            return b;
        }
        throw new PackageManager.NameNotFoundException(id);
    }

    /** Every icon gets the same rounded square, whatever shape it came in. */
    private static Bitmap draw(Drawable d, int px) {
        Bitmap b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        if (Build.VERSION.SDK_INT >= 26 && d instanceof AdaptiveIconDrawable) {
            AdaptiveIconDrawable a = (AdaptiveIconDrawable) d;
            int over = Math.round(px * .25f); // Its layers are half as big again as the part that is meant to show.
            for (Drawable layer : new Drawable[] {a.getBackground(), a.getForeground()}) if (layer != null) { layer.setBounds(-over, -over, px + over, px + over); layer.draw(c); }
        } else {
            c.drawColor(0xFFFFFFFF);
            int in = Math.round(px * .13f);
            d.setBounds(in, in, px - in, px - in);
            d.draw(c);
        }
        Paint cut = new Paint(Paint.ANTI_ALIAS_FLAG);
        cut.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
        Path corners = squircle(px);
        corners.setFillType(Path.FillType.INVERSE_WINDING);
        c.drawPath(corners, cut);
        return b;
    }

    static Path squircle(float s) {
        Path p = new Path();
        float r = s / 2;
        for (int i = 0; i <= 90; i++) {
            double t = Math.PI * 2 * i / 90, x = Math.cos(t), y = Math.sin(t);
            float px = (float) (r + r * Math.signum(x) * Math.pow(Math.abs(x), .42)), py = (float) (r + r * Math.signum(y) * Math.pow(Math.abs(y), .42));
            if (i == 0) p.moveTo(px, py); else p.lineTo(px, py);
        }
        p.close();
        return p;
    }

    // ---- The dock: the apps opened last ----
    static void opened(Context c, String id) {
        List<String> l = new ArrayList<>(Arrays.asList(Store.prefs(c).getString("recent", "").split("\n")));
        if (l.size() > 3 ? l.subList(0, 3).contains(id) : l.contains(id)) return; // Already in the dock: icons there should not jump about.
        l.add(0, id);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < Math.min(6, l.size()); i++) if (!l.get(i).isEmpty()) b.append(b.length() > 0 ? "\n" : "").append(l.get(i));
        Store.prefs(c).edit().putString("recent", b.toString()).apply();
    }

    static List<App> dock(Context c, List<App> all) {
        List<App> out = new ArrayList<>();
        for (App a : all) if (pinned(c).contains(a.id) && out.size() < 3) out.add(a);
        for (String id : Store.prefs(c).getString("recent", "").split("\n")) for (App a : all) if (a.id.equals(id) && !out.contains(a) && out.size() < 3) out.add(a);
        for (App a : new App[] {find(all, maps(c)), music(all), like(all, PHONE_LIKE)}) if (a != null && !out.contains(a) && out.size() < 3) out.add(a);
        for (App a : all) if (!a.hidden && !a.own() && !out.contains(a) && out.size() < 3) out.add(a);
        return out;
    }

    static Set<String> pinned(Context c) { return new HashSet<>(Store.prefs(c).getStringSet("pins", new HashSet<>())); }

    static App find(List<App> all, String pkg) {
        for (App a : all) if (a.pkg().equals(pkg)) return a;
        return null;
    }

    static App music(List<App> all) {
        for (String m : MUSIC) { App a = find(all, m); if (a != null) return a; }
        return like(all, MUSIC_LIKE);
    }

    private static App like(List<App> all, Pattern p) {
        for (App a : all) if (p.matcher(a.pkg().toLowerCase(Locale.ROOT)).find()) return a;
        return null;
    }

    // ---- Maps ----
    static boolean installed(Context c, String pkg) { return c.getPackageManager().getLaunchIntentForPackage(pkg) != null; }

    /** The maps app to use, or null to let Android choose. */
    static String maps(Context c) {
        String chosen = Store.prefs(c).getString("maps", null);
        if (chosen != null && installed(c, chosen)) return chosen;
        for (String m : MAPS) if (installed(c, m)) return m;
        return null;
    }

    /** Turn-by-turn where the maps app allows it; other apps show the place first. */
    static Intent directions(Context c, String to) {
        String m = maps(c);
        if (GOOGLE_MAPS.equals(m) || "com.google.android.apps.mapslite".equals(m)) return new Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + Uri.encode(to))).setPackage(m);
        if ("com.waze".equals(m)) return new Intent(Intent.ACTION_VIEW, Uri.parse("https://waze.com/ul?q=" + Uri.encode(to) + "&navigate=yes")).setPackage(m);
        return nearby(c, to);
    }

    static Intent nearby(Context c, String what) { return new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(what))).setPackage(maps(c)); }
}
