package com.hondaplex.audio;

import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.util.*;

/** Runs PlexApi, StreamProxy and the CA list against a fake Plex on a desktop JVM. */
public class MockPlexTest {
    static byte[] song = new byte[300000];
    static int polls;
    static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
        System.out.println("ok   " + what);
    }
    public static void main(String[] a) throws Exception {
        new Random(1).nextBytes(song);
        final HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        final String url = "http://127.0.0.1:" + s.getAddress().getPort();
        s.createContext("/", new HttpHandler() { public void handle(HttpExchange x) throws IOException {
            String p = x.getRequestURI().toString(), t = x.getRequestHeaders().getFirst("X-Plex-Token"), r;
            int code = 200;
            if (p.equals("/api/v2/pins")) { r = "{\"id\":7,\"code\":\"AB12\",\"authToken\":null}"; code = 201; }
            else if (p.equals("/api/v2/pins/7")) r = "{\"authToken\":" + (polls++ == 0 ? "null" : "\"acct\"") + "}";
            else if (p.startsWith("/api/v2/resources")) r = "[{\"name\":\"Phone\",\"provides\":\"player\",\"connections\":[]},"
                + "{\"name\":\"Home\",\"provides\":\"server\",\"accessToken\":\"srv\",\"connections\":["
                + "{\"uri\":\"" + url + "\",\"local\":false,\"relay\":false},"
                + "{\"uri\":\"http://127.0.0.1:1\",\"local\":true,\"relay\":false}]}]";
            else if (!"srv".equals(t)) { r = ""; code = 401; }
            else if (p.equals("/library/sections")) r = "{\"MediaContainer\":{\"Directory\":[{\"key\":\"1\",\"type\":\"movie\",\"title\":\"Films\"},{\"key\":\"2\",\"type\":\"artist\",\"title\":\"Music\"}]}}";
            else if (p.startsWith("/library/sections/2/all?type=8&")) r = "{\"MediaContainer\":{\"totalSize\":2,\"Metadata\":[{\"type\":\"artist\",\"title\":\"Björk\",\"ratingKey\":\"" + (p.contains("Start=0") ? 10 : 11) + "\",\"key\":\"/library/metadata/10/children\"}]}}";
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
        check(h.items.size() == 2 && h.items.get(0).title.equals("Music"), "home shows music and playlists only");
        PlexApi.Page ar = api.list(h.items.get(0).path, 0);
        check(ar.items.get(0).title.equals("Björk") && ar.next == 1, "artists, with another page");
        check(api.list(h.items.get(0).path, 1).next == -1, "last page");
        PlexApi.Item t = api.list(ar.items.get(0).path, 0).items.get(0);
        check(t.isTrack() && t.subtitle.equals("Björk") && !PlexApi.playsDirectly(t), "track; ALAC needs converting");
        StreamProxy proxy = new StreamProxy(api);
        String u = proxy.publish(api.streamUrl(t, false));
        check(Arrays.equals(get(u, null, 200), song), "proxy streams the whole file");
        check(Arrays.equals(get(u, "bytes=1000-", 206), Arrays.copyOfRange(song, 1000, song.length)), "proxy seeks");
        get(u + "x", null, 404); check(true, "proxy refuses unknown paths");
        api.serverToken = "bad";
        try { api.home(); check(false, "401"); } catch (PlexApi.HttpError e) { check(e.status == 401, "expired sign-in detected"); }
        check(Tls.roots(new FileInputStream("assets/cacert.pem")).size() > 100, "CA list loads");
        System.exit(0);
    }
    static byte[] get(String u, String range, int want) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
        if (range != null) c.setRequestProperty("Range", range);
        if (c.getResponseCode() != want) throw new AssertionError("status " + c.getResponseCode());
        return want == 404 ? null : c.getInputStream().readAllBytes();
    }
}
