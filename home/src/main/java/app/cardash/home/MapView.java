package app.cardash.home;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.LruCache;
import android.view.View;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** A small street map around the car, from OpenStreetMap pictures. Kept on the display for a month, as their rules ask. */
final class MapView extends View {
    private static final int TILE = 256, MOST_FILES = 1500;
    private static final long FRESH = 30 * 86400000L;
    private static final ExecutorService work = Executors.newFixedThreadPool(2);
    private static final Handler main = new Handler(Looper.getMainLooper());
    /** About 3 MB at most: two bytes for each dot. */
    private static final LruCache<String, Bitmap> tiles = new LruCache<>(24);
    /** When to ask again for a picture that is on its way or failed. */
    private static final Map<String, Long> wait = new HashMap<>();
    private static MapView shown;

    private final Look look;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG), mark = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final Path arrow = new Path();
    private double lat, lon;
    private float bearing;
    private boolean on, any;
    private int zoom = 16;

    MapView(Context c, Look look) {
        super(c);
        this.look = look;
        ColorMatrix m = new ColorMatrix();
        if (look.light) {
            m.setSaturation(.45f);
        } else {
            ColorMatrix calm = new ColorMatrix(), dim = new ColorMatrix(new float[] {.78f, 0, 0, 0, 14, 0, .78f, 0, 0, 15, 0, 0, .78f, 0, 19, 0, 0, 0, 1, 0});
            // Inverted, then turned back to the right hues: dark land, bright names.
            m.set(new float[] {.574f, -1.43f, -.144f, 0, 255, -.426f, -.43f, -.144f, 0, 255, -.426f, -1.43f, .856f, 0, 255, 0, 0, 0, 1, 0});
            calm.setSaturation(.35f);
            m.postConcat(calm);
            m.postConcat(dim);
        }
        paint.setColorFilter(new ColorMatrixColorFilter(m));
        float s = look.u * 17;
        arrow.moveTo(0, -s);
        arrow.lineTo(s * .74f, s * .85f);
        arrow.lineTo(0, s * .45f);
        arrow.lineTo(-s * .74f, s * .85f);
        arrow.close();
    }

    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); shown = this; }
    @Override protected void onDetachedFromWindow() { if (shown == this) shown = null; super.onDetachedFromWindow(); }

    static void clear() { tiles.evictAll(); }

    void at(double lat, double lon, float bearing, double kmh, boolean on) {
        int z = kmh > 65 ? 15 : kmh < 50 ? 16 : zoom;
        if (any && z == zoom && on == this.on && Math.abs(lat - this.lat) < 1e-6 && Math.abs(lon - this.lon) < 1e-6 && bearing == this.bearing) return;
        zoom = z;
        any = true;
        this.lat = lat;
        this.lon = lon;
        this.on = on;
        if (kmh > 3) this.bearing = bearing; // Standing still, GPS points anywhere.
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        c.drawColor(look.light ? 0xFFEDEEF1 : 0xFF17191D);
        if (!any) return;
        float size = TILE * Math.max(1, look.u);
        double n = 1 << zoom, r = Math.toRadians(Math.max(-85, Math.min(85, lat)));
        double x = (lon + 180) / 360 * n, y = (1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2 * n;
        float cx = getWidth() * .5f, cy = getHeight() * .54f;
        if (on) {
            for (int ty = (int) Math.floor(y - cy / size); ty <= y + (getHeight() - cy) / size; ty++) {
                for (int tx = (int) Math.floor(x - cx / size); tx <= x + (getWidth() - cx) / size; tx++) {
                    if (ty < 0 || ty >= n) continue;
                    Bitmap b = tile((int) ((tx % n + n) % n), ty);
                    if (b == null) continue;
                    float left = Math.round(cx + (tx - x) * size), top = Math.round(cy + (ty - y) * size);
                    box.set(left, top, left + size + 1, top + size + 1);
                    c.drawBitmap(b, null, box, paint);
                }
            }
        }
        c.save();
        c.translate(cx, cy);
        mark.setStyle(Paint.Style.FILL);
        mark.setColor(0x332F7BF6);
        c.drawCircle(0, 0, look.u * 42, mark);
        mark.setColor(0xFFFFFFFF);
        c.drawCircle(0, 0, look.u * 27, mark);
        mark.setColor(Look.ROUTE);
        c.rotate(bearing);
        c.drawPath(arrow, mark);
        c.restore();
    }

    private Bitmap tile(int x, int y) {
        String key = zoom + "_" + x + "_" + y;
        Bitmap b = tiles.get(key);
        if (b != null) return b;
        Long until = wait.get(key);
        long now = SystemClock.elapsedRealtime();
        if (until != null && now < until) return null;
        if (wait.size() > 300) wait.clear();
        wait.put(key, now + 30000);
        Context c = getContext().getApplicationContext();
        String address = "https://tile.openstreetmap.org/" + zoom + "/" + x + "/" + y + ".png";
        work.execute(() -> {
            Bitmap got = fetch(c, key, address);
            main.post(() -> {
                if (got == null) { if (shown != null) shown.postInvalidateDelayed(31000); return; }
                tiles.put(key, got);
                wait.remove(key);
                if (shown != null) shown.invalidate();
            });
        });
        return null;
    }

    private static Bitmap fetch(Context c, String key, String address) {
        File dir = new File(c.getCacheDir(), "map"), f = new File(dir, key);
        boolean there = f.exists();
        try {
            if (!there || System.currentTimeMillis() - f.lastModified() > FRESH && f.lastModified() > 0) {
                byte[] b = Net.get(c, address);
                if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("No folder");
                File part = new File(dir, key + ".part");
                try (FileOutputStream out = new FileOutputStream(part)) { out.write(b); }
                if (!part.renameTo(f)) throw new IOException("Not saved");
                if (Math.random() < .02) tidy(dir);
            }
        } catch (IOException | RuntimeException e) {
            if (!there) return null; // An old picture is better than none.
        }
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inPreferredConfig = Bitmap.Config.RGB_565;
        o.inDither = true;
        Bitmap b = BitmapFactory.decodeFile(f.getPath(), o);
        if (b == null) f.delete();
        return b;
    }

    private static void tidy(File dir) {
        File[] all = dir.listFiles();
        if (all == null || all.length <= MOST_FILES) return;
        long[] age = new long[all.length];
        for (int i = 0; i < all.length; i++) age[i] = all[i].lastModified();
        Arrays.sort(age);
        long limit = age[all.length - MOST_FILES * 3 / 4];
        for (File f : all) if (f.lastModified() < limit) f.delete();
    }
}
