package com.oldtube.app;

import android.content.Context;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URL;
import java.security.KeyStore;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.List;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

/**
 * Networking helpers that make HTTPS work on Android 4.3:
 *  - TLS 1.2 is switched on (it is present but disabled by default before Android 5).
 *  - A bundled CA list (assets/cacert.pem) is used as a fallback when the
 *    system trust store does not know a certificate authority.
 */
public class Net {

    static final String UA =
            "Mozilla/5.0 (Linux; Android 4.3; GT-I9300) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/30.0.0.0 Mobile Safari/537.36";

    private static SSLSocketFactory factory;

    public static synchronized void init(Context ctx) {
        if (factory != null) return;
        System.setProperty("http.keepAlive", "false");
        try {
            final X509TrustManager sys = findTm(null);
            X509TrustManager extraTm = null;
            try {
                KeyStore ks = loadBundle(ctx);
                if (ks != null && ks.size() > 0) extraTm = findTm(ks);
            } catch (Exception ignored) {
            }
            final X509TrustManager extra = extraTm;

            TrustManager combined = new X509TrustManager() {
                @Override
                public void checkClientTrusted(X509Certificate[] chain, String authType)
                        throws CertificateException {
                    sys.checkClientTrusted(chain, authType);
                }

                @Override
                public void checkServerTrusted(X509Certificate[] chain, String authType)
                        throws CertificateException {
                    try {
                        sys.checkServerTrusted(chain, authType);
                    } catch (CertificateException e) {
                        if (extra == null) throw e;
                        extra.checkServerTrusted(chain, authType);
                    }
                }

                @Override
                public X509Certificate[] getAcceptedIssuers() {
                    return sys.getAcceptedIssuers();
                }
            };

            SSLContext sc = SSLContext.getInstance("TLS");
            sc.init(null, new TrustManager[]{combined}, null);
            factory = new Tls12Factory(sc.getSocketFactory());
        } catch (Exception e) {
            factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
        }
    }

    private static X509TrustManager findTm(KeyStore ks) throws Exception {
        TrustManagerFactory tmf =
                TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(ks);
        for (TrustManager tm : tmf.getTrustManagers()) {
            if (tm instanceof X509TrustManager) return (X509TrustManager) tm;
        }
        throw new IllegalStateException("no X509TrustManager");
    }

    /** Reads assets/cacert.pem (a PEM bundle) into an in-memory key store. */
    private static KeyStore loadBundle(Context ctx) throws Exception {
        InputStream is;
        try {
            is = ctx.getAssets().open("cacert.pem");
        } catch (IOException e) {
            return null;
        }
        KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
        ks.load(null, null);
        CertificateFactory cf = CertificateFactory.getInstance("X.509");
        BufferedReader r = new BufferedReader(new InputStreamReader(is, "US-ASCII"));
        StringBuilder sb = null;
        String line;
        int n = 0;
        while ((line = r.readLine()) != null) {
            if (line.startsWith("-----BEGIN CERTIFICATE-----")) {
                sb = new StringBuilder();
                sb.append(line).append('\n');
            } else if (sb != null) {
                sb.append(line).append('\n');
                if (line.startsWith("-----END CERTIFICATE-----")) {
                    try {
                        X509Certificate c = (X509Certificate) cf.generateCertificate(
                                new ByteArrayInputStream(sb.toString().getBytes("US-ASCII")));
                        ks.setCertificateEntry("ca" + (n++), c);
                    } catch (Exception ignored) {
                        // skip a certificate this Android version cannot parse
                    }
                    sb = null;
                }
            }
        }
        r.close();
        return ks;
    }

    /** Wraps a factory so every SSL socket has TLS 1.2 enabled. */
    private static class Tls12Factory extends SSLSocketFactory {
        private final SSLSocketFactory d;

        Tls12Factory(SSLSocketFactory d) {
            this.d = d;
        }

        private Socket fix(Socket s) {
            if (s instanceof SSLSocket) {
                SSLSocket ss = (SSLSocket) s;
                try {
                    List<String> want = new ArrayList<String>();
                    String[] supported = ss.getSupportedProtocols();
                    String[] pref = {"TLSv1.2", "TLSv1.1", "TLSv1"};
                    for (String p : pref) {
                        for (String q : supported) {
                            if (q.equals(p)) want.add(p);
                        }
                    }
                    if (!want.isEmpty()) ss.setEnabledProtocols(want.toArray(new String[0]));
                } catch (Exception ignored) {
                }
            }
            return s;
        }

        @Override
        public String[] getDefaultCipherSuites() {
            return d.getDefaultCipherSuites();
        }

        @Override
        public String[] getSupportedCipherSuites() {
            return d.getSupportedCipherSuites();
        }

        @Override
        public Socket createSocket() throws IOException {
            return fix(d.createSocket());
        }

        @Override
        public Socket createSocket(Socket s, String host, int port, boolean autoClose)
                throws IOException {
            return fix(d.createSocket(s, host, port, autoClose));
        }

        @Override
        public Socket createSocket(String host, int port) throws IOException {
            return fix(d.createSocket(host, port));
        }

        @Override
        public Socket createSocket(String host, int port, InetAddress la, int lp)
                throws IOException {
            return fix(d.createSocket(host, port, la, lp));
        }

        @Override
        public Socket createSocket(InetAddress host, int port) throws IOException {
            return fix(d.createSocket(host, port));
        }

        @Override
        public Socket createSocket(InetAddress a, int port, InetAddress la, int lp)
                throws IOException {
            return fix(d.createSocket(a, port, la, lp));
        }
    }

    /** Opens a connection, following redirects by hand (also http<->https). */
    public static HttpURLConnection open(String url, String range, int timeoutMs)
            throws IOException {
        String cur = url;
        for (int i = 0; i < 6; i++) {
            URL u = new URL(cur);
            HttpURLConnection c = (HttpURLConnection) u.openConnection();
            if (c instanceof HttpsURLConnection && factory != null) {
                ((HttpsURLConnection) c).setSSLSocketFactory(factory);
            }
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(timeoutMs);
            c.setReadTimeout(timeoutMs);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Accept-Encoding", "identity");
            if (range != null) c.setRequestProperty("Range", range);
            int code = c.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) throw new IOException("Redirect without Location");
                cur = new URL(u, loc).toString();
                continue;
            }
            return c;
        }
        throw new IOException("Too many redirects");
    }

    public static String getString(String url, int timeoutMs) throws IOException {
        HttpURLConnection c = open(url, null, timeoutMs);
        try {
            int code = c.getResponseCode();
            if (code >= 400) throw new IOException("HTTP " + code);
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            int total = 0;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
                total += n;
                if (total > 4 * 1024 * 1024) throw new IOException("Response too large");
            }
            in.close();
            return bo.toString("UTF-8");
        } finally {
            c.disconnect();
        }
    }
}
