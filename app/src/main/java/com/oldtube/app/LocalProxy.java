package com.oldtube.app;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Locale;

/**
 * Tiny HTTP server on 127.0.0.1. The old built-in MediaPlayer cannot do modern HTTPS,
 * so it plays http://127.0.0.1:PORT/... and this class fetches the real stream
 * over HTTPS (with TLS 1.2 + our CA list) and passes the bytes through, including Range requests.
 */
public class LocalProxy implements Runnable {

    private ServerSocket server;
    private volatile String target;
    private volatile boolean running;

    public void setTarget(String url) {
        target = url;
    }

    public int start() throws IOException {
        server = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
        running = true;
        Thread t = new Thread(this, "oldtube-proxy");
        t.setDaemon(true);
        t.start();
        return server.getLocalPort();
    }

    public void stop() {
        running = false;
        try {
            if (server != null) server.close();
        } catch (IOException ignored) {
        }
    }

    @Override
    public void run() {
        while (running) {
            try {
                final Socket s = server.accept();
                Thread t = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        handle(s);
                    }
                });
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                break;
            }
        }
    }

    private void handle(Socket s) {
        HttpURLConnection c = null;
        try {
            s.setSoTimeout(60000);
            BufferedReader in =
                    new BufferedReader(new InputStreamReader(s.getInputStream(), "ISO-8859-1"));
            String first = in.readLine();
            if (first == null) return;
            String range = null;
            String h;
            while ((h = in.readLine()) != null && h.length() > 0) {
                if (h.toLowerCase(Locale.US).startsWith("range:")) range = h.substring(6).trim();
            }

            OutputStream out = s.getOutputStream();
            String url = target;
            if (url == null) {
                out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                        .getBytes("ISO-8859-1"));
                out.flush();
                return;
            }

            c = Net.open(url, range, 20000);
            int code = c.getResponseCode();
            if (code != 200 && code != 206) {
                out.write(("HTTP/1.1 " + code + " Error\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                        .getBytes("ISO-8859-1"));
                out.flush();
                return;
            }

            StringBuilder sb = new StringBuilder();
            sb.append("HTTP/1.1 ").append(code).append(code == 206 ? " Partial Content" : " OK")
                    .append("\r\n");
            String type = c.getContentType();
            sb.append("Content-Type: ").append(type != null ? type : "video/mp4").append("\r\n");
            String len = c.getHeaderField("Content-Length");
            if (len != null) sb.append("Content-Length: ").append(len).append("\r\n");
            String cr = c.getHeaderField("Content-Range");
            if (cr != null) sb.append("Content-Range: ").append(cr).append("\r\n");
            sb.append("Accept-Ranges: bytes\r\nConnection: close\r\n\r\n");
            out.write(sb.toString().getBytes("ISO-8859-1"));

            InputStream body = c.getInputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = body.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            out.flush();
        } catch (Exception ignored) {
            // the player closes connections when it seeks or stops; that is normal
        } finally {
            if (c != null) c.disconnect();
            try {
                s.close();
            } catch (IOException ignored) {
            }
        }
    }
}
