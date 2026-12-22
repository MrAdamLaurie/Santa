package com.hondaplex.audio;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocketFactory;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Plex HTTP calls. No Android UI classes, so it can be tested on a desktop JVM. */
class PlexApi {
    static final int PAGE = 200;

    static class Item {
        String title = "", subtitle = "", path;      // path: what to open; null for a track
        String ratingKey, partKey, codec = "";       // set for tracks
        boolean video;                               // a film, episode or clip
        int viewOffset, duration;                    // milliseconds
        boolean isTrack() { return partKey != null; }
    }
    static class Page {
        final List<Item> items = new ArrayList<Item>();
        int next = -1;                               // offset of the next page, or -1
    }
    static class Pin { long id; String code; }
    static class HttpError extends IOException {
        final int status;
        HttpError(int s) { super("Server answered HTTP " + s); status = s; }
    }

    private final String plexTv, clientId;
    private final SSLSocketFactory tls;
    volatile String base, serverToken, serverName;

    PlexApi(String plexTv, String clientId, SSLSocketFactory tls) {
        this.plexTv = plexTv; this.clientId = clientId; this.tls = tls;
    }

    HttpURLConnection open(String url, String token, int timeoutMs) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        if (tls != null && c instanceof HttpsURLConnection) ((HttpsURLConnection) c).setSSLSocketFactory(tls);
        c.setConnectTimeout(timeoutMs);
        c.setReadTimeout(Math.max(timeoutMs, 20000));
        c.setRequestProperty("Accept", "application/json");
        c.setRequestProperty("X-Plex-Client-Identifier", clientId);
        c.setRequestProperty("X-Plex-Product", "Car Plex");
        c.setRequestProperty("X-Plex-Version", "0.2");
        c.setRequestProperty("X-Plex-Platform", "Android");
        if (token != null) c.setRequestProperty("X-Plex-Token", token);
        return c;
    }

    private String text(HttpURLConnection c) throws IOException {
        try {
            int s = c.getResponseCode();
            if (s < 200 || s > 299) throw new HttpError(s);
            InputStream in = c.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[16384];
            for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
            return out.toString("UTF-8");
        } finally { c.disconnect(); }
    }

    Pin createPin() throws IOException, JSONException {
        HttpURLConnection c = open(plexTv + "/api/v2/pins", null, 15000);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setFixedLengthStreamingMode(0);
        c.getOutputStream().close();
        JSONObject o = new JSONObject(text(c));
        Pin p = new Pin();
        p.id = o.getLong("id"); p.code = o.getString("code");
        return p;
    }

    /** Returns the account token once the code has been entered, otherwise null. */
    String checkPin(long id) throws IOException, JSONException {
        JSONObject o = new JSONObject(text(open(plexTv + "/api/v2/pins/" + id, null, 15000)));
        String t = o.isNull("authToken") ? "" : o.optString("authToken");
        return t.length() == 0 ? null : t;
    }

    /** Finds the first reachable server: local addresses, then remote, then Plex's relay. */
    void connect(String accountToken) throws IOException, JSONException {
        JSONArray all = new JSONArray(text(open(
                plexTv + "/api/v2/resources?includeHttps=1&includeRelay=1", accountToken, 15000)));
        for (int pass = 0; pass < 3; pass++) {
            for (int i = 0; i < all.length(); i++) {
                JSONObject r = all.getJSONObject(i);
                JSONArray cs = r.optJSONArray("connections");
                if (!r.optString("provides").contains("server") || cs == null) continue;
                String token = r.isNull("accessToken") ? accountToken : r.getString("accessToken");
                for (int k = 0; k < cs.length(); k++) {
                    JSONObject c = cs.getJSONObject(k);
                    int kind = c.optBoolean("relay") ? 2 : c.optBoolean("local") ? 0 : 1;
                    if (kind != pass) continue;
                    String uri = c.getString("uri");
                    try {
                        text(open(uri + "/library/sections", token, 4000));
                    } catch (IOException e) { continue; }
                    base = uri; serverToken = token; serverName = r.optString("name", "Plex");
                    return;
                }
            }
        }
        throw new IOException("No Plex server could be reached");
    }

    Page home() throws IOException, JSONException {
        Page p = new Page();
        JSONArray d = container("/library/sections").optJSONArray("Directory");
        for (int i = 0; d != null && i < d.length(); i++) {
            JSONObject o = d.getJSONObject(i);
            String type = o.optString("type");
            int list = "movie".equals(type) ? 1 : "show".equals(type) ? 2 : "artist".equals(type) ? 8 : 0;
            if (list == 0) continue;
            Item it = new Item();
            it.title = o.optString("title");
            it.path = "/library/sections/" + o.getString("key") + "/all?type=" + list;
            p.items.add(it);
        }
        Item deck = new Item();
        deck.title = "Continue watching"; deck.path = "/library/onDeck";
        p.items.add(0, deck);
        Item pl = new Item();
        pl.title = "Music playlists"; pl.path = "/playlists?playlistType=audio";
        p.items.add(pl);
        return p;
    }

    Page list(String path, int start) throws IOException, JSONException {
        JSONObject mc = container(path + (path.indexOf('?') < 0 ? "?" : "&")
                + "X-Plex-Container-Start=" + start + "&X-Plex-Container-Size=" + PAGE);
        Page p = new Page();
        JSONArray m = mc.optJSONArray("Metadata");
        int count = m == null ? 0 : m.length();
        for (int i = 0; i < count; i++) {
            JSONObject o = m.getJSONObject(i);
            Item it = new Item();
            it.title = o.optString("title");
            it.ratingKey = o.optString("ratingKey");
            String type = o.optString("type");
            if ("movie".equals(type) || "episode".equals(type) || "clip".equals(type)) {
                it.video = true;
                it.viewOffset = o.optInt("viewOffset");
                it.duration = o.optInt("duration");
                it.subtitle = "episode".equals(type) ? o.optString("grandparentTitle") + "  S"
                        + o.optInt("parentIndex") + " E" + o.optInt("index") : o.optString("year");
            } else if ("track".equals(type)) {
                it.subtitle = o.optString("originalTitle", o.optString("grandparentTitle"));
                JSONArray media = o.optJSONArray("Media");
                if (media == null || media.length() == 0) continue;
                it.codec = media.getJSONObject(0).optString("audioCodec");
                JSONArray parts = media.getJSONObject(0).optJSONArray("Part");
                if (parts == null || parts.length() == 0) continue;
                it.partKey = parts.getJSONObject(0).getString("key");
            } else {
                it.path = o.getString("key");
                it.subtitle = o.has("year") ? o.optString("year") : "";
            }
            p.items.add(it);
        }
        if (count > 0 && start + count < mc.optInt("totalSize", 0)) p.next = start + count;
        return p;
    }

    private JSONObject container(String path) throws IOException, JSONException {
        return new JSONObject(text(open(base + path, serverToken, 10000))).getJSONObject("MediaContainer");
    }

    /**
     * Always converted to H.264 and AAC at up to 720p and 2 Mbps: plenty for this screen,
     * safe for its decoder, and roughly 1 GB an hour on a phone hotspot.
     */
    String videoUrl(Item t, String session) throws IOException {
        return base + "/video/:/transcode/universal/start.m3u8?path="
                + URLEncoder.encode("/library/metadata/" + t.ratingKey, "UTF-8")
                + "&mediaIndex=0&partIndex=0&protocol=hls&fastSeek=1&directPlay=0&directStream=0"
                + "&videoResolution=1280x720&maxVideoBitrate=2000&videoQuality=100&subtitles=burn"
                + "&session=" + session + "&X-Plex-Session-Identifier=" + session;
    }

    void report(Item t, String session, String state, int at) {
        quietly("/:/timeline?ratingKey=" + t.ratingKey + "&key=%2Flibrary%2Fmetadata%2F" + t.ratingKey
                + "&state=" + state + "&time=" + at + "&duration=" + t.duration
                + "&X-Plex-Session-Identifier=" + session);
        quietly("/video/:/transcode/universal/" + ("stopped".equals(state) ? "stop" : "ping") + "?session=" + session);
    }

    private void quietly(String path) {
        try { text(open(base + path, serverToken, 8000)); } catch (IOException ignored) { }
    }

    /** Formats Android 4.2 decodes itself; everything else is converted to MP3 by the server. */
    static boolean playsDirectly(Item t) {
        return "mp3".equals(t.codec) || "aac".equals(t.codec) || "flac".equals(t.codec) || "vorbis".equals(t.codec);
    }

    String streamUrl(Item t, boolean convert) throws IOException {
        if (!convert) return base + t.partKey;
        return base + "/music/:/transcode/universal/start.mp3?path="
                + URLEncoder.encode("/library/metadata/" + t.ratingKey, "UTF-8")
                + "&mediaIndex=0&partIndex=0&protocol=http&directPlay=0&directStream=0&musicBitrate=192"
                + "&session=" + URLEncoder.encode(clientId + "-" + t.ratingKey, "UTF-8");
    }
}
