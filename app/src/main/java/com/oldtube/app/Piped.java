package com.oldtube.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Second backend: public Piped servers (their proxies often keep working when Invidious is blocked). */
public class Piped {

    private static final List<String> instances = new ArrayList<String>();
    static String current;
    private static String nextToken;

    private static synchronized void loadInstances() {
        if (!instances.isEmpty()) return;
        try {
            String body = Net.getString("https://piped-instances.kavin.rocks/", 10000);
            JSONArray a = new JSONArray(body);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                String api = o.optString("api_url", "");
                while (api.endsWith("/")) api = api.substring(0, api.length() - 1);
                if (api.startsWith("https://") && !instances.contains(api)) instances.add(api);
            }
            Collections.shuffle(instances);
        } catch (Exception ignored) {
        }
    }

    /** need: "[" for a JSON array, otherwise a key that must exist in the returned JSON object. */
    private static String[] call(String path, String need, String avoid) throws IOException {
        List<String> list = new ArrayList<String>();
        String m = Invidious.manualServer();
        if (m != null) list.add(m);
        if (current != null && !list.contains(current)) list.add(current);
        loadInstances();
        synchronized (Piped.class) {
            for (String s : instances) if (!list.contains(s)) list.add(s);
        }
        if (avoid != null && list.size() > 1) list.remove(avoid);
        if (list.isEmpty()) throw new IOException("no Piped servers");
        IOException last = null;
        int tried = 0;
        for (String base : list) {
            if (tried++ >= 7) break;
            try {
                String body = Net.getString(base + path, 9000).trim();
                if (need.equals("[")) {
                    if (body.startsWith("[")) {
                        current = base;
                        return new String[]{base, body};
                    }
                } else if (body.startsWith("{")) {
                    JSONObject o = new JSONObject(body);
                    if (!o.has("error") && o.has(need)) {
                        current = base;
                        return new String[]{base, body};
                    }
                }
                last = new IOException("bad answer from " + base);
            } catch (IOException e) {
                last = e;
            } catch (Exception e) {
                last = new IOException(String.valueOf(e.getMessage()));
            }
        }
        throw new IOException(last == null ? "failed" : String.valueOf(last.getMessage()));
    }

    private static Invidious.Video item(JSONObject o) {
        String url = o.optString("url", "");
        int k = url.indexOf("v=");
        if (k < 0) return null;
        String id = url.substring(k + 2);
        int amp = id.indexOf('&');
        if (amp > 0) id = id.substring(0, amp);
        if (id.length() == 0) return null;
        String type = o.optString("type", "stream");
        if (!"stream".equals(type)) return null;
        Invidious.Video v = new Invidious.Video();
        v.id = id;
        v.title = o.optString("title", id);
        v.author = o.optString("uploaderName", "");
        v.seconds = Math.max(0, o.optInt("duration", 0));
        String th = o.optString("thumbnail", "");
        v.thumb = th.startsWith("http") ? th : null;
        return v;
    }

    public static List<Invidious.Video> home() throws Exception {
        String[] r = call("/trending?region=US", "[", null);
        JSONArray a = new JSONArray(r[1]);
        List<Invidious.Video> out = new ArrayList<Invidious.Video>();
        for (int i = 0; i < a.length(); i++) {
            Invidious.Video v = item(a.getJSONObject(i));
            if (v != null) out.add(v);
        }
        if (out.isEmpty()) throw new IOException("empty trending");
        return out;
    }

    public static List<Invidious.Video> search(String q, int page) throws Exception {
        String eq = URLEncoder.encode(q, "UTF-8");
        String path;
        if (page > 1) {
            if (nextToken == null) throw new IOException("no more pages");
            path = "/nextpage/search?nextpage=" + URLEncoder.encode(nextToken, "UTF-8")
                    + "&q=" + eq + "&filter=videos";
        } else {
            path = "/search?q=" + eq + "&filter=videos";
        }
        String[] r = call(path, "items", null);
        JSONObject o = new JSONObject(r[1]);
        String nt = o.optString("nextpage", "");
        nextToken = (nt.length() == 0 || "null".equals(nt)) ? null : nt;
        JSONArray a = o.getJSONArray("items");
        List<Invidious.Video> out = new ArrayList<Invidious.Video>();
        for (int i = 0; i < a.length(); i++) {
            Invidious.Video v = item(a.getJSONObject(i));
            if (v != null) out.add(v);
        }
        if (out.isEmpty()) throw new IOException("empty search");
        return out;
    }

    /** Picks a combined audio+video MP4 stream, preferring 360p. */
    public static String resolve(String id, String avoid) throws Exception {
        String[] r = call("/streams/" + URLEncoder.encode(id, "UTF-8"), "videoStreams", avoid);
        JSONArray a = new JSONObject(r[1]).getJSONArray("videoStreams");
        String best = null;
        int bestScore = Integer.MAX_VALUE;
        for (int i = 0; i < a.length(); i++) {
            JSONObject s = a.getJSONObject(i);
            if (s.optBoolean("videoOnly", true)) continue;
            String mime = s.optString("mimeType", "");
            if (!mime.startsWith("video/mp4")) continue;
            String url = s.optString("url", "");
            if (!url.startsWith("http")) continue;
            int h = s.optInt("height", 0);
            if (h == 0) {
                try {
                    h = Integer.parseInt(s.optString("quality", "360p").replaceAll("[^0-9]", ""));
                } catch (Exception e) {
                    h = 360;
                }
            }
            int score = Math.abs(h - 360);
            if (score < bestScore) {
                bestScore = score;
                best = url;
            }
        }
        if (best == null) throw new IOException("no MP4 stream on " + r[0]);
        return best;
    }
}
