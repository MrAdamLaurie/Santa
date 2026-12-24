package com.hondaplex.audio;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.UUID;

/**
 * Android 4.2's MediaPlayer can't use our modern TLS, so it plays from this loopback
 * server, which fetches the real stream. A random path stops other apps using it.
 */
class StreamProxy {
    private final PlexApi api;
    private final ServerSocket server;
    private String prefix, folder;   // prefix + X is served from folder + X

    StreamProxy(PlexApi api) throws IOException {
        this.api = api;
        server = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
        Thread t = new Thread("stream-proxy") {
            @Override public void run() {
                while (true) {
                    final Socket s;
                    try { s = server.accept(); } catch (IOException e) { return; }
                    Thread w = new Thread("stream") {
                        @Override public void run() {
                            try { serve(s); } catch (IOException ignored) {   // player hung up or network dropped
                            } finally { try { s.close(); } catch (IOException ignored) { } }
                        }
                    };
                    w.setDaemon(true);
                    w.start();
                }
            }
        };
        t.setDaemon(true);
        t.start();
    }

    synchronized String publish(String url) {
        int q = url.indexOf('?');
        int cut = url.lastIndexOf('/', q < 0 ? url.length() : q) + 1;
        folder = url.substring(0, cut);           // video playlists point at files beside or below them
        prefix = "/" + UUID.randomUUID() + "/";
        return "http://127.0.0.1:" + server.getLocalPort() + prefix + url.substring(cut);
    }

    void close() { try { server.close(); } catch (IOException ignored) { } }

    private void serve(Socket s) throws IOException {
        s.setSoTimeout(15000);
        BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), "ISO-8859-1"));
        String first = in.readLine(), range = null;
        if (first == null) return;
        for (String h; (h = in.readLine()) != null && h.length() > 0; )
            if (h.regionMatches(true, 0, "Range:", 0, 6)) range = h.substring(6).trim();
        OutputStream out = s.getOutputStream();
        String[] req = first.split(" ");
        String url;
        synchronized (this) {
            url = req.length > 1 && prefix != null && req[1].startsWith(prefix) && !req[1].contains("..")
                    ? folder + req[1].substring(prefix.length()) : null;
        }
        if (url == null) { out.write(head("404 Not Found")); return; }

        HttpURLConnection c = api.open(url, api.serverToken, 10000);
        try {
            c.setRequestProperty("Accept", "*/*");
            c.setRequestProperty("Accept-Encoding", "identity");
            if (range != null) c.setRequestProperty("Range", range);
            int status = c.getResponseCode();
            StringBuilder h = new StringBuilder("HTTP/1.1 " + status + " X\r\nConnection: close\r\n");
            for (String n : new String[]{"Content-Type", "Content-Length", "Content-Range", "Accept-Ranges"})
                if (c.getHeaderField(n) != null) h.append(n + ": " + c.getHeaderField(n) + "\r\n");
            out.write(h.append("\r\n").toString().getBytes("ISO-8859-1"));
            if (status >= 400 || "HEAD".equals(req[0])) return;
            InputStream body = c.getInputStream();
            byte[] b = new byte[32768];
            for (int n; (n = body.read(b)) > 0; ) out.write(b, 0, n);
            out.flush();
        } finally { c.disconnect(); }
    }

    private static byte[] head(String status) throws IOException {
        return ("HTTP/1.1 " + status + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").getBytes("ISO-8859-1");
    }
}
