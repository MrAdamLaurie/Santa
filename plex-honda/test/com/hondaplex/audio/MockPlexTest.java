package com.hondaplex.audio;

import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.util.*;

/** Runs PlexApi, StreamProxy and the CA list against a fake Plex on a desktop JVM. */
public class MockPlexTest {
    static byte[] song = new byte[300000];
    static int polls;
    static volatile String seen = "";
    static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
        System.out.println("ok   " + what);
    }
    public static void main(String[] a) {
        try { run(); System.exit(0); } catch (Throwable e) { e.printStackTrace(); System.exit(1); }   // the fake server would keep the JVM alive
    }
    static void run() throws Exception {
        new Random(1).nextBytes(song);
        final HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        final String url = "http://127.0.0.1:" + s.getAddress().getPort();
        s.createContext("/", new HttpHandler() { public void handle(HttpExchange x) throws IOException {
            String p = x.getRequestURI().toString(), t = x.getRequestHeaders().getFirst("X-Plex-Token"), r;
            int code = 200; seen += p + "\n";
            if (p.equals("/api/v2/pins")) { r = "{\"id\":7,\"code\":\"AB12\",\"authToken\":null}"; code = 201; }
            else if (p.equals("/api/v2/pins/7")) r = "{\"authToken\":" + (polls++ == 0 ? "null" : "\"acct\"") + "}";
            else if (p.startsWith("/api/v2/resources")) r = "[{\"name\":\"Phone\",\"provides\":\"player\",\"connections\":[]},"
                + "{\"name\":\"Home\",\"provides\":\"server\",\"accessToken\":\"srv\",\"connections\":["
                + "{\"uri\":\"" + url + "\",\"local\":false,\"relay\":false},"
                + "{\"uri\":\"http://127.0.0.1:1\",\"local\":true,\"relay\":false}]}]";
            else if (!"srv".equals(t)) { r = ""; code = 401; }
            else if (p.equals("/library/sections")) r = "{\"MediaContainer\":{\"Directory\":[{\"key\":\"1\",\"type\":\"movie\",\"title\":\"Films\"},{\"key\":\"2\",\"type\":\"artist\",\"title\":\"Music\"}]}}";
            else if (p.startsWith("/library/sections/2/all?type=8&")) r = "{\"MediaContainer\":{\"totalSize\":2,\"Metadata\":[{\"type\":\"artist\",\"title\":\"Björk\",\"ratingKey\":\"" + (p.contains("Start=0") ? 10 : 11) + "\",\"key\":\"/library/metadata/10/children\"}]}}";
            else if (p.startsWith("/library/sections/1/all?type=1&")) r = "{\"MediaContainer\":{\"totalSize\":1,\"Metadata\":[{\"type\":\"movie\",\"title\":\"Elf\",\"year\":2003,\"ratingKey\":\"20\",\"key\":\"/library/metadata/20\",\"viewOffset\":60000,\"duration\":5820000}]}}";
            else if (p.startsWith("/video/:/transcode/universal/start.m3u8?path=%2Flibrary%2Fmetadata%2F20&")) r = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=2000000\nsession/sess/base/index.m3u8\n";
            else if (p.equals("/video/:/transcode/universal/session/sess/base/00000.ts")) r = "TS";
            else if (p.startsWith("/library/metadata/10/children?")) r = "{\"MediaContainer\":{\"totalSize\":1,\"Metadata\":[{\"type\":\"track\",\"title\":\"Song\",\"grandparentTitle\":\"Björk\",\"ratingKey\":\"12\",\"Media\":[{\"audioCodec\":\"alac\",\"Part\":[{\"key\":\"/library/parts/1/file.m4a\"}]}]}]}}";
            else if (p.equals("/library/parts/1/file.m4a")) {
                String g = x.getRequestHeaders().getFirst("Range");
                int from = g == null ? 0 : Integer.parseInt(g.replaceAll("\\D", ""));
                if (g != null) x.getResponseHeaders().set("Content-Range", "bytes " + from + "-299999/300000");
                x.sendResponseHeaders(g == null ? 200 : 206, song.length - from);
                x.getResponseBody().write(song, from, song.length - from); x.close(); return;
            } else { r = ""; code = 404; }
            byte[] b = r.getBytes("UTF-8");
            x.sendResponseHeaders(code, b.length == 0 ? -1 : b.length);
            if (b.length > 0) x.getResponseBody().write(b);
            x.close();
        } });
        s.start();
        PlexApi api = new PlexApi(url, "id", null);
        PlexApi.Pin pin = api.createPin();
        check(pin.code.equals("AB12"), "link code");
        check(api.checkPin(pin.id) == null, "code not entered yet");
        check("acct".equals(api.checkPin(pin.id)), "code entered");
        api.connect("acct");
        check(api.base.equals(url) && api.serverToken.equals("srv"), "skips dead local address, uses remote");
        PlexApi.Page h = api.home();
        check(h.items.size() == 4 && h.items.get(1).path.endsWith("type=1") && h.items.get(2).title.equals("Music"), "home shows films, music and playlists");
        PlexApi.Page ar = api.list(h.items.get(2).path, 0);
        check(ar.items.get(0).title.equals("Björk") && ar.next == 1, "artists, with another page");
        check(api.list(h.items.get(2).path, 1).next == -1, "last page");
        PlexApi.Item t = api.list(ar.items.get(0).path, 0).items.get(0);
        check(t.isTrack() && t.subtitle.equals("Björk") && !PlexApi.playsDirectly(t), "track; ALAC needs converting");
        StreamProxy proxy = new StreamProxy(api);
        String u = proxy.publish(api.streamUrl(t, false));
        check(Arrays.equals(get(u, null, 200), song), "proxy streams the whole file");
        check(Arrays.equals(get(u, "bytes=1000-", 206), Arrays.copyOfRange(song, 1000, song.length)), "proxy seeks");
        get(u.replaceFirst("/[0-9a-f-]{36}/", "/guess/"), null, 404); check(true, "proxy refuses unknown paths");
        PlexApi.Item film = api.list(h.items.get(1).path, 0).items.get(0);
        check(film.video && !film.isTrack() && film.viewOffset == 60000, "film, with resume point");
        String v = proxy.publish(api.videoUrl(film, "sess"));
        String m3u = new String(get(v, null, 200), "UTF-8").trim();
        check(m3u.endsWith("session/sess/base/index.m3u8"), "video playlist through proxy");
        check(new String(get(new URL(new URL(v), "session/sess/base/00000.ts").toString(), null, 200)).equals("TS"), "video segment by relative address");
        api.report(film, "sess", "stopped", 61000);
        check(seen.contains("state=stopped&time=61000") && seen.contains("universal/stop?session=sess"), "position saved, conversion stopped");

        ParkGuard g = new ParkGuard();
        check(g.waitMs(0) > 0, "no GPS: locked");
        g.onSpeed(0, 1000); g.onSpeed(0.4f, 6000);
        check(g.waitMs(5000) > 0 && g.waitMs(6000) == 0, "still for 5 s: unlocked");
        check(g.waitMs(17000) > 0, "GPS lost: locked");
        g.onSpeed(0, 18000);
        check(g.waitMs(18000) > 0, "GPS back: counts again");
        g.onSpeed(5, 19000);
        check(g.waitMs(19000) > 0, "moving: locked");
        for (int i = 20; i <= 80; i++) g.onSpeed(0, i * 1000);
        check(g.waitMs(79000) > 0 && g.waitMs(80000) == 0, "after moving: needs a full minute");
        api.serverToken = "bad";
        try { api.home(); check(false, "401"); } catch (PlexApi.HttpError e) { check(e.status == 401, "expired sign-in detected"); }
        check(Tls.roots(new FileInputStream("assets/cacert.pem")).size() > 100, "CA list loads");
    }
    static byte[] get(String u, String range, int want) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
        if (range != null) c.setRequestProperty("Range", range);
        if (c.getResponseCode() != want) throw new AssertionError("status " + c.getResponseCode());
        return want == 404 ? null : c.getInputStream().readAllBytes();
    }
}
