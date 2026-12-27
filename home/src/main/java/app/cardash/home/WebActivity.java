package app.cardash.home;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

/**
 * YouTube's own website, full screen. It runs in a process of its own that ends when it is closed, so it costs the home
 * screen no memory. Video is covered and paused while the car moves.
 */
public class WebActivity extends Activity implements LocationListener {
    static final String VIDEO = "https://m.youtube.com/", MUSIC = "https://music.youtube.com/";

    private FrameLayout frame;
    private WebView web;
    private View full, cover;
    private WebChromeClient.CustomViewCallback fullDone;
    private boolean video;

    @SuppressLint("SetJavaScriptEnabled")
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        video = !MUSIC.equals(getIntent().getDataString());
        float u = Math.max(.6f, Math.min(getResources().getDisplayMetrics().widthPixels, getResources().getDisplayMetrics().heightPixels) / 600f);
        Look k = new Look(this, false, u);
        frame = new FrameLayout(this);
        frame.setBackgroundColor(Color.BLACK);
        frame.setOnApplyWindowInsetsListener((v, i) -> { v.setPadding(i.getSystemWindowInsetLeft(), i.getSystemWindowInsetTop(), i.getSystemWindowInsetRight(), i.getSystemWindowInsetBottom()); return i; });
        setContentView(frame);
        try { web = new WebView(this); } catch (RuntimeException e) { note(k, "This display has no web viewer. Update Android System WebView"); home(k); return; }
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true); // The page is nothing without it.
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        web.setBackgroundColor(Color.BLACK);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return outside(r.getUrl()); }
            @SuppressWarnings("deprecation")
            @Override public boolean shouldOverrideUrlLoading(WebView v, String url) { return outside(Uri.parse(url)); }
            @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) { finish(); return true; } // Out of memory: close, don't crash.
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onShowCustomView(View v, CustomViewCallback done) {
                if (full != null) { done.onCustomViewHidden(); return; }
                full = v;
                fullDone = done;
                frame.addView(v, 1, match());
                bars(false);
            }
            @Override public void onHideCustomView() { small(); }
        });
        frame.addView(web, match());
        home(k);
        web.loadUrl(video ? VIDEO : MUSIC);
        if (video && Store.prefs(this).getBoolean("lock", true) && DriveService.allowed(this)) {
            try { ((LocationManager) getSystemService(LOCATION_SERVICE)).requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, this); } catch (SecurityException | IllegalArgumentException e) { /* No GPS: nothing to lock by. */ }
            cover = note(k, "Video comes back when the car has stopped");
            cover.setVisibility(View.GONE);
        }
    }

    private static FrameLayout.LayoutParams match() { return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT); }

    /** Only YouTube and Google's own consent and sign-in pages open here. */
    private static boolean outside(Uri u) {
        String h = u.getHost();
        if (!"https".equals(u.getScheme()) || h == null) return true;
        return !(h.equals("youtu.be") || h.equals("youtube.com") || h.endsWith(".youtube.com") || h.equals("google.com") || h.endsWith(".google.com"));
    }

    private void home(Look k) {
        int s = k.px(52);
        FrameLayout b = new FrameLayout(this);
        b.setBackground(k.touch(0xE0121316, 26));
        b.setContentDescription("Home");
        b.setOnClickListener(v -> { startActivity(new Intent(this, HomeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); if (video) finish(); });
        ImageView i = new ImageView(this);
        i.setImageResource(R.drawable.ic_home);
        i.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        b.addView(i, new FrameLayout.LayoutParams(s / 2, s / 2, Gravity.CENTER));
        FrameLayout.LayoutParams l = new FrameLayout.LayoutParams(s, s, Gravity.BOTTOM | Gravity.START);
        l.setMargins(k.px(12), 0, 0, k.px(64));
        frame.addView(b, l);
    }

    private View note(Look k, String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTypeface(Look.bold);
        t.setTextColor(Color.WHITE);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, k.px(26));
        t.setGravity(Gravity.CENTER);
        t.setBackgroundColor(Color.BLACK);
        t.setClickable(true);
        frame.addView(t, frame.getChildCount() > 1 ? frame.getChildCount() - 1 : 0, match()); // Under the home button.
        return t;
    }

    @SuppressWarnings("deprecation")
    private void bars(boolean on) { getWindow().getDecorView().setSystemUiVisibility(on ? 0 : View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY); }

    private void small() {
        if (full == null) return;
        frame.removeView(full);
        full = null;
        fullDone.onCustomViewHidden();
        bars(true);
    }

    private int still = 3;
    private Location before;

    @Override public void onLocationChanged(Location l) {
        if (cover == null) return;
        double v = before == null ? l.getSpeed() : Logic.speed(l.hasSpeed(), l.getSpeed(), (l.getElapsedRealtimeNanos() - before.getElapsedRealtimeNanos()) / 1e9, before.distanceTo(l), l.getAccuracy());
        before = l;
        still = v * 3.6 > 8 ? 0 : still + 1;
        boolean lock = still < 3;
        if (lock == (cover.getVisibility() == View.VISIBLE)) return;
        if (lock) { small(); web.evaluateJavascript("document.querySelectorAll('video').forEach(function(v){v.pause()})", null); }
        cover.setVisibility(lock ? View.VISIBLE : View.GONE);
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() { if (full != null) small(); else if (web != null && web.canGoBack()) web.goBack(); else super.onBackPressed(); }

    @Override protected void onPause() { super.onPause(); if (web != null && video) web.onPause(); }
    @Override protected void onResume() { super.onResume(); if (web != null) web.onResume(); }

    @Override protected void onDestroy() {
        ((LocationManager) getSystemService(LOCATION_SERVICE)).removeUpdates(this);
        if (web != null) { frame.removeView(web); web.destroy(); }
        super.onDestroy();
        if (isFinishing()) android.os.Process.killProcess(android.os.Process.myPid()); // Its own process: give everything back at once.
    }

    @Override public void onStatusChanged(String p, int s, Bundle b) {}
    @Override public void onProviderEnabled(String p) {}
    @Override public void onProviderDisabled(String p) {}
}
