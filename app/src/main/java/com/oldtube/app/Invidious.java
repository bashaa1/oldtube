package com.oldtube.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;

/** Talks to a public Invidious server (JSON API) so the phone never has to run YouTube's JavaScript. */
public class Invidious {

    public static class Video {
        public String id;
        public String title;
        public String author;
        public int seconds;
        /** Full thumbnail URL if the server gave one (Piped), else null. */
        public String thumb;
    }

    /** Server that answered last, from either backend (used for failover). */
    private static volatile String lastUsed;

    /** The user's own server (cleaned), or null. */
    public static String manualServer() {
        return clean(manual);
    }

    private static String both(Exception piped, Exception inv) {
        return "Piped: " + piped.getMessage() + " | Invidious: " + inv.getMessage();
    }

    /** Home page: Piped first, then Invidious. */
    public static List<Video> home() throws Exception {
        try {
            List<Video> r = Piped.home();
            lastUsed = Piped.current;
            return r;
        } catch (Exception pe) {
            try {
                List<Video> r = invHome();
                lastUsed = current;
                return r;
            } catch (Exception ie) {
                throw new IOException(both(pe, ie));
            }
        }
    }

    public static List<Video> search(String q, int page) throws Exception {
        try {
            List<Video> r = Piped.search(q, page);
            lastUsed = Piped.current;
            return r;
        } catch (Exception pe) {
            try {
                List<Video> r = invSearch(q, page);
                lastUsed = current;
                return r;
            } catch (Exception ie) {
                throw new IOException(both(pe, ie));
            }
        }
    }

    public static String resolve(String id, String avoid) throws Exception {
        try {
            String u = Piped.resolve(id, avoid);
            lastUsed = Piped.current;
            return u;
        } catch (Exception pe) {
            try {
                String u = invResolve(id, avoid);
                lastUsed = current;
                return u;
            } catch (Exception ie) {
                throw new IOException(both(pe, ie));
            }
        }
    }

    private static final List<String> instances = new ArrayList<String>();
    private static String current;
    /** Server typed in by the user (optional). */
    public static String manual;

    private static synchronized void loadInstances() {
        if (!instances.isEmpty()) return;
        try {
            String body = Net.getString(
                    "https://api.invidious.io/instances.json?sort_by=type,health", 10000);
            JSONArray arr = new JSONArray(body);
            for (int i = 0; i < arr.length(); i++) {
                JSONArray e = arr.getJSONArray(i);
                JSONObject o = e.getJSONObject(1);
                if ("https".equals(o.optString("type")) && o.optBoolean("api", false)) {
                    String uri = o.optString("uri", "");
                    while (uri.endsWith("/")) uri = uri.substring(0, uri.length() - 1);
                    if (uri.startsWith("https://") && !instances.contains(uri)) instances.add(uri);
                }
            }
        } catch (Exception ignored) {
        }
    }

    private static String clean(String s) {
        if (s == null) return null;
        s = s.trim();
        if (s.length() == 0) return null;
        if (!s.startsWith("http://") && !s.startsWith("https://")) s = "https://" + s;
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s;
    }

    /** Returns {server, body}. Tries the manual server, the last good one, then the public list. */
    private static String[] call(String path, boolean wantArray, int maxServers, String avoid)
            throws IOException {
        List<String> list = new ArrayList<String>();
        String m = clean(manual);
        if (m != null) list.add(m);
        if (current != null && !list.contains(current)) list.add(current);
        loadInstances();
        synchronized (Invidious.class) {
            for (String s : instances) if (!list.contains(s)) list.add(s);
        }
        if (avoid != null && list.size() > 1) list.remove(avoid);
        if (list.isEmpty()) {
            throw new IOException("No servers found. Check the internet, or set one with the Server button.");
        }
        IOException last = null;
        int tried = 0;
        for (String base : list) {
            if (tried++ >= maxServers) break;
            try {
                String body = Net.getString(base + path, 9000).trim();
                if (wantArray) {
                    if (body.startsWith("[")) {
                        current = base;
                        return new String[]{base, body};
                    }
                } else if (body.startsWith("{")) {
                    JSONObject o = new JSONObject(body);
                    if (!o.has("error") && o.has("formatStreams")) {
                        current = base;
                        return new String[]{base, body};
                    }
                }
                last = new IOException("Bad answer from " + base);
            } catch (IOException e) {
                last = e;
            } catch (Exception e) {
                last = new IOException(String.valueOf(e.getMessage()));
            }
        }
        throw new IOException("All servers failed (" + (last == null ? "?" : last.getMessage())
                + "). Try again or pick another server.");
    }

    /** Server that answered last (used for thumbnails and for failover). */
    public static String currentServer() {
        return lastUsed;
    }

    public static String thumbUrl(String id) {
        String c = current;
        return c == null ? null : c + "/vi/" + id + "/mqdefault.jpg";
    }

    private static List<Video> invSearch(String q, int page) throws Exception {
        String path = "/api/v1/search?type=video&page=" + page
                + "&fields=type,title,videoId,author,lengthSeconds&q="
                + URLEncoder.encode(q, "UTF-8");
        String[] r = call(path, true, 6, null);
        return parse(r[1]);
    }

    /** Home page: trending videos (falls back to "popular"). */
    private static List<Video> invHome() throws Exception {
        String f = "fields=type,title,videoId,author,lengthSeconds";
        String[] r;
        try {
            r = call("/api/v1/trending?" + f, true, 6, null);
        } catch (Exception e) {
            r = call("/api/v1/popular?" + f, true, 6, null);
        }
        return parse(r[1]);
    }

    private static List<Video> parse(String json) throws Exception {
        JSONArray arr = new JSONArray(json);
        List<Video> out = new ArrayList<Video>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            if (!"video".equals(o.optString("type", "video"))) continue;
            String id = o.optString("videoId", "");
            if (id.length() == 0) continue;
            Video v = new Video();
            v.id = id;
            v.title = o.optString("title", id);
            v.author = o.optString("author", "");
            v.seconds = o.optInt("lengthSeconds", 0);
            out.add(v);
        }
        return out;
    }

    /** Returns a direct MP4 (usually 360p, itag 18) URL for the video. */
    private static String invResolve(String id, String avoidServer) throws Exception {
        String path = "/api/v1/videos/" + URLEncoder.encode(id, "UTF-8")
                + "?local=true&fields=formatStreams";
        String[] r = call(path, false, 6, avoidServer);
        String base = r[0];
        JSONArray fs = new JSONObject(r[1]).getJSONArray("formatStreams");
        String best = null;
        String fallback = null;
        for (int i = 0; i < fs.length(); i++) {
            JSONObject f = fs.getJSONObject(i);
            String url = f.optString("url", "");
            if (url.length() == 0) continue;
            if (url.startsWith("/")) url = base + url;
            if ("18".equals(f.optString("itag"))) best = url;
            if (fallback == null && "mp4".equals(f.optString("container"))) fallback = url;
        }
        if (best != null) return best;
        if (fallback != null) return fallback;
        throw new IOException("This server has no MP4 stream for the video. Try another server.");
    }
}
