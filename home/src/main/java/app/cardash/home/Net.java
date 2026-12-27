package app.cardash.home;

import android.content.Context;
import android.os.Build;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

/** Small downloads. Never call on the main thread. */
final class Net {
    private static final int MOST = 2_000_000;
    private static SSLSocketFactory old;

    private Net() {}

    /** For larger files: follows GitHub to where it keeps them. */
    static HttpURLConnection open(Context c, String url) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        if (Build.VERSION.SDK_INT < 26 && h instanceof HttpsURLConnection) ((HttpsURLConnection) h).setSSLSocketFactory(withNewRoots(c));
        h.setConnectTimeout(20000);
        h.setReadTimeout(20000);
        h.setRequestProperty("User-Agent", "CarDash");
        h.setRequestProperty("Accept-Encoding", "identity"); // Else the size may be missing.
        return h;
    }

    static byte[] get(Context c, String url) throws IOException {
        HttpsURLConnection h = (HttpsURLConnection) new URL(url).openConnection();
        if (Build.VERSION.SDK_INT < 26) h.setSSLSocketFactory(withNewRoots(c));
        h.setConnectTimeout(10000);
        h.setReadTimeout(10000);
        h.setRequestProperty("User-Agent", "CarDash/0.1 (Android car home screen)"); // Else Android sends the display's model.
        try {
            if (h.getResponseCode() != HttpURLConnection.HTTP_OK) throw new IOException("Answer " + h.getResponseCode());
            try (InputStream in = h.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] b = new byte[8192];
                for (int n; (n = in.read(b)) > 0; ) {
                    out.write(b, 0, n);
                    if (out.size() > MOST) throw new IOException("Too large");
                }
                return out.toByteArray();
            }
        } finally {
            h.disconnect();
        }
    }

    /** Android before 7.1.1 does not know Let's Encrypt, which the weather service uses. Its two roots are added to the ones Android has. */
    private static synchronized SSLSocketFactory withNewRoots(Context c) throws IOException {
        if (old != null) return old;
        try (InputStream in = c.getResources().openRawResource(R.raw.roots)) {
            KeyStore more = KeyStore.getInstance(KeyStore.getDefaultType());
            more.load(null, null);
            int n = 0;
            for (Certificate x : CertificateFactory.getInstance("X.509").generateCertificates(in)) more.setCertificateEntry("root" + n++, x);
            SSLContext s = SSLContext.getInstance("TLS");
            s.init(null, new TrustManager[] {new Either(trust(null), trust(more))}, null);
            return old = s.getSocketFactory();
        } catch (GeneralSecurityException e) {
            throw new IOException(e);
        }
    }

    private static X509TrustManager trust(KeyStore k) throws GeneralSecurityException {
        TrustManagerFactory f = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        f.init(k);
        for (TrustManager t : f.getTrustManagers()) if (t instanceof X509TrustManager) return (X509TrustManager) t;
        throw new GeneralSecurityException("No trust manager");
    }

    /** Accepts a server only if one of the two full checks accepts it. */
    private static final class Either implements X509TrustManager {
        private final X509TrustManager a, b;

        Either(X509TrustManager a, X509TrustManager b) { this.a = a; this.b = b; }

        @Override public void checkClientTrusted(X509Certificate[] chain, String type) throws CertificateException { a.checkClientTrusted(chain, type); }

        @Override public void checkServerTrusted(X509Certificate[] chain, String type) throws CertificateException {
            try { a.checkServerTrusted(chain, type); } catch (CertificateException e) { b.checkServerTrusted(chain, type); }
        }

        @Override public X509Certificate[] getAcceptedIssuers() {
            X509Certificate[] x = a.getAcceptedIssuers(), y = b.getAcceptedIssuers(), all = java.util.Arrays.copyOf(x, x.length + y.length);
            System.arraycopy(y, 0, all, x.length, y.length);
            return all;
        }
    }
}
