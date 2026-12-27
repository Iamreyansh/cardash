package app.cardash.home;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** An optional greeting, once after the car starts. Skipped after a short stop From Car Home (MIT). */
final class Welcome {
    static final int OFF = 0, SPOKEN = 1, OWN = 2;
    private static final String LINE = "Welcome aboard. All systems are ready. Please fasten your seatbelt, and enjoy the drive.";
    /** Kept here while it plays, or Android may throw it away halfway. */
    private static MediaPlayer playing;
    private Welcome() {}

    static File file(Context c) { return new File(c.getFilesDir(), "welcome"); }

    static int choice(Context c) { return Store.prefs(c).getInt("voice", OFF); }

    /** Call once, right after the car started. */
    static void maybe(Context c) {
        if (choice(c) == OFF) return;
        long alive = Store.prefs(c).getLong("alive", 0);
        Handler h = new Handler(Looper.getMainLooper());
        h.postDelayed(new Runnable() {
            private int tries;
            @Override public void run() {
                // The clock may be wrong until the display is online. Wait a little for it, to tell a short stop from a new drive.
                if (alive > 0 && Store.now() < alive && tries++ < 20) { h.postDelayed(this, 1000); return; }
                if (Logic.welcome(Store.now(), alive)) play(c, null);
            }
        }, 1500);
    }

    private static Object focus;

    /** Turns the music down while on. */
    @SuppressWarnings("deprecation")
    private static void quiet(AudioManager am, AudioAttributes a, boolean on) {
        if (Build.VERSION.SDK_INT >= 26) {
            if (on) am.requestAudioFocus((AudioFocusRequest) (focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(a).build()));
            else if (focus != null) am.abandonAudioFocusRequest((AudioFocusRequest) focus);
        } else if (on) am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK);
        else am.abandonAudioFocus(null);
    }

    static boolean save(Context c, Uri from) {
        File part = new File(c.getFilesDir(), "part");
        try (InputStream in = c.getContentResolver().openInputStream(from); OutputStream out = new FileOutputStream(part)) {
            byte[] b = new byte[16384];
            long all = 0;
            for (int n; (n = in.read(b)) > 0; ) {
                all += n;
                if (all > 5_000_000) return false;
                out.write(b, 0, n);
            }
        } catch (IOException | RuntimeException e) {
            return false;
        }
        return part.renameTo(file(c));
    }

    /** failed runs when there is nothing on this display that can say it. */
    static void play(Context c, Runnable failed) {
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        AudioAttributes a = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
        if (choice(c) == OWN) {
            MediaPlayer p = MediaPlayer.create(c, Uri.fromFile(file(c)), null, a, am.generateAudioSessionId());
            if (p == null) { if (failed != null) failed.run(); return; }
            p.setOnCompletionListener(x -> { x.release(); playing = null; quiet(am, a, false); });
            quiet(am, a, true);
            playing = p;
            p.start();
            return;
        }
        Handler main = new Handler(Looper.getMainLooper());
        TextToSpeech[] t = new TextToSpeech[1];
        t[0] = new TextToSpeech(c, status -> main.post(() -> {
            if (status != TextToSpeech.SUCCESS || t[0].setLanguage(java.util.Locale.ENGLISH) < 0) {
                t[0].shutdown();
                if (failed != null) failed.run();
                return;
            }
            t[0].setAudioAttributes(a);
            t[0].setSpeechRate(.92f);
            t[0].setOnUtteranceProgressListener(new UtteranceProgressListener() {
                private void end() { main.post(() -> { quiet(am, a, false); t[0].shutdown(); }); }
                @Override public void onStart(String id) {}
                @Override public void onDone(String id) { end(); }
                @Override public void onError(String id) { end(); }
            });
            quiet(am, a, true);
            if (t[0].speak(LINE, TextToSpeech.QUEUE_FLUSH, null, "welcome") != TextToSpeech.SUCCESS) { quiet(am, a, false); t[0].shutdown(); }
        }));
    }
}
