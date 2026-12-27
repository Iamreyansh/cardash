package app.cardash.home;

import android.content.ComponentName;
import android.content.Context;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.KeyEvent;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Follows whichever app is playing, and controls that app. Based on Car Home (MIT). */
final class Media {
    private final Context c;
    private final Runnable onChange;
    private final Map<MediaController, MediaController.Callback> watched = new HashMap<>();
    private MediaSession.Token newest;
    private boolean listening;
    /** False until notification access is allowed; the buttons then work as plain media keys. */
    boolean allowed;

    Media(Context c, Runnable onChange) { this.c = c; this.onChange = onChange; }

    private final MediaSessionManager.OnActiveSessionsChangedListener changed = this::watch;

    private MediaSessionManager manager() { return (MediaSessionManager) c.getSystemService(Context.MEDIA_SESSION_SERVICE); }
    private AudioManager audio() { return (AudioManager) c.getSystemService(Context.AUDIO_SERVICE); }

    void start() {
        ComponentName me = new ComponentName(c, MediaAccess.class);
        try {
            if (!listening) manager().addOnActiveSessionsChangedListener(changed, me);
            listening = allowed = true;
            watch(manager().getActiveSessions(me));
        } catch (SecurityException e) {
            allowed = false;
            onChange.run();
        }
    }

    void stop() {
        if (listening) manager().removeOnActiveSessionsChangedListener(changed);
        listening = false;
        for (Map.Entry<MediaController, MediaController.Callback> e : watched.entrySet()) e.getKey().unregisterCallback(e.getValue());
        watched.clear();
    }

    private void watch(List<MediaController> now) {
        for (Map.Entry<MediaController, MediaController.Callback> e : watched.entrySet()) e.getKey().unregisterCallback(e.getValue());
        watched.clear();
        if (now != null) for (MediaController m : now) {
            if (m.getPackageName().equals("com.android.server.telecom")) continue; // Headset button, not music.
            MediaController.Callback k = new MediaController.Callback() {
                private boolean was = playing(m);
                @Override public void onPlaybackStateChanged(PlaybackState s) {
                    boolean is = playing(m);
                    if (is && !was) newest = m.getSessionToken();
                    was = is;
                    onChange.run();
                }
                @Override public void onMetadataChanged(MediaMetadata d) { onChange.run(); }
            };
            watched.put(m, k);
            m.registerCallback(k);
        }
        onChange.run();
    }

    static boolean playing(MediaController m) {
        PlaybackState s = m == null ? null : m.getPlaybackState();
        return s != null && (s.getState() == PlaybackState.STATE_PLAYING || s.getState() == PlaybackState.STATE_BUFFERING);
    }

    /** The newest app playing; else the one used last, even if paused; else null. */
    MediaController current() {
        MediaController first = null, paused = null;
        String last = lastApp();
        for (MediaController m : watched.keySet()) {
            if (playing(m)) {
                if (m.getSessionToken().equals(newest)) return remember(m);
                if (first == null) first = m;
            } else if (paused == null && m.getPackageName().equals(last) && title(m) != null) paused = m;
        }
        return first != null ? remember(first) : paused;
    }

    private MediaController remember(MediaController m) {
        if (!m.getPackageName().equals(lastApp())) Store.prefs(c).edit().putString("player", m.getPackageName()).apply();
        return m;
    }

    String lastApp() { return Store.prefs(c).getString("player", ""); }

    static String title(MediaController m) { return word(m, MediaMetadata.METADATA_KEY_DISPLAY_TITLE, MediaMetadata.METADATA_KEY_TITLE); }
    static String artist(MediaController m) { return word(m, MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM_ARTIST, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE); }

    private static String word(MediaController m, String... keys) {
        MediaMetadata d = m == null ? null : m.getMetadata();
        if (d != null) for (String k : keys) { CharSequence t = d.getText(k); if (!TextUtils.isEmpty(t)) return t.toString(); }
        return null;
    }

    static android.graphics.Bitmap art(MediaController m) {
        MediaMetadata d = m == null ? null : m.getMetadata();
        if (d == null) return null;
        android.graphics.Bitmap b = d.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (b == null) b = d.getBitmap(MediaMetadata.METADATA_KEY_ART);
        return b != null ? b : d.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
    }

    /** 0 to 1, or -1 when the app doesn't say. */
    static float progress(MediaController m) {
        MediaMetadata d = m == null ? null : m.getMetadata();
        PlaybackState s = m == null ? null : m.getPlaybackState();
        long all = d == null ? 0 : d.getLong(MediaMetadata.METADATA_KEY_DURATION);
        if (s == null || all <= 0 || s.getPosition() < 0) return -1;
        double at = s.getPosition();
        if (s.getState() == PlaybackState.STATE_PLAYING && s.getLastPositionUpdateTime() > 0) at += (SystemClock.elapsedRealtime() - s.getLastPositionUpdateTime()) * s.getPlaybackSpeed();
        return (float) Math.max(0, Math.min(1, at / all));
    }

    static boolean can(MediaController m, long action) { return m != null && m.getPlaybackState() != null && (m.getPlaybackState().getActions() & action) != 0; }

    /** Returns false if there was nothing to control, so the caller can open an app instead. */
    boolean press(int key) {
        MediaController m = allowed ? current() : null;
        if (m == null) {
            boolean active = audio().isMusicActive();
            audio().dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, key));
            audio().dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, key));
            return active;
        }
        MediaController.TransportControls t = m.getTransportControls();
        if (key == KeyEvent.KEYCODE_MEDIA_NEXT) { if (can(m, PlaybackState.ACTION_SKIP_TO_NEXT)) t.skipToNext(); }
        else if (key == KeyEvent.KEYCODE_MEDIA_PREVIOUS) { if (can(m, PlaybackState.ACTION_SKIP_TO_PREVIOUS)) t.skipToPrevious(); }
        else if (playing(m)) t.pause();
        else t.play();
        return true;
    }
}
