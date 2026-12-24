package com.hondaplex.audio;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.conscrypt.Conscrypt;

public class MainActivity extends Activity implements PlayerService.Listener {
    /** One screen of the browser. */
    private static class Screen {
        String title, path;          // path null = home
        List<PlexApi.Item> items = new ArrayList<PlexApi.Item>();
        int next = -1, scroll;
    }
    private interface Job { Object run() throws Exception; }
    private abstract static class Done { abstract void ok(Object result); }

    private final Handler ui = new Handler();
    private final ArrayList<Screen> stack = new ArrayList<Screen>();
    private SharedPreferences prefs;
    private TextView header, message, now;
    private Button action, playPause;
    private ListView list;
    private int jobId;               // results from an older job are ignored
    private boolean dead;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        prefs = getSharedPreferences("plex", MODE_PRIVATE);
        buildUi();
        start();
    }

    @Override protected void onResume() { super.onResume(); PlayerService.listener = this; onPlayerChanged(); }
    @Override protected void onPause() { PlayerService.listener = null; super.onPause(); }
    @Override protected void onDestroy() { dead = true; ui.removeCallbacksAndMessages(null); super.onDestroy(); }

    // ---- sign-in and connection ----

    private void start() {
        stack.clear();
        header.setText("Plex");
        show("Connecting…", null, null);
        final String token = prefs.getString("token", null);
        run(new Job() { public Object run() throws Exception {
            if (PlayerService.api == null) {
                String id = prefs.getString("client", null);
                if (id == null) {
                    id = UUID.randomUUID().toString();
                    prefs.edit().putString("client", id).commit();
                }
                PlayerService.api = new PlexApi("https://plex.tv", id,
                        Tls.factory(getAssets().open("cacert.pem"), Conscrypt.newProvider()));
            }
            if (token == null) return PlayerService.api.createPin();
            if (PlayerService.api.base == null) PlayerService.api.connect(token);
            return null;
        } }, new Done() { void ok(Object r) {
            if (r != null) waitForPin((PlexApi.Pin) r); else openScreen("Library", null);
        } });
    }

    private void waitForPin(final PlexApi.Pin pin) {
        show("On your phone, go to plex.tv/link and enter\n\n" + pin.code, "New code", new Runnable() {
            public void run() { start(); } });
        final int mine = jobId;
        ui.postDelayed(new Runnable() { public void run() {
            if (mine != jobId) return;
            MainActivity.this.run(new Job() { public Object run() throws Exception {
                return PlayerService.api.checkPin(pin.id);
            } }, new Done() { void ok(Object t) {
                if (t == null) { waitForPin(pin); return; }
                prefs.edit().putString("token", (String) t).commit();
                start();
            } });
        } }, 3000);
    }

    // ---- browsing ----

    private void openScreen(String title, String path) {
        if (!stack.isEmpty()) top().scroll = list.getFirstVisiblePosition();
        Screen s = new Screen();
        s.title = title; s.path = path;
        stack.add(s);
        load(s, 0);
    }

    private Screen top() { return stack.get(stack.size() - 1); }

    private void load(final Screen s, final int from) {
        header.setText(s.title);
        if (from == 0) show("Loading…", null, null);
        run(new Job() { public Object run() throws Exception {
            return s.path == null ? PlayerService.api.home() : PlayerService.api.list(s.path, from);
        } }, new Done() { void ok(Object r) {
            PlexApi.Page p = (PlexApi.Page) r;
            s.items.addAll(p.items);
            s.next = p.next;
            if (from > 0) s.scroll = list.getFirstVisiblePosition();
            showList(s);
        } });
    }

    private void showList(Screen s) {
        header.setText(s.title);
        if (s.items.isEmpty()) { show("Nothing here", null, null); return; }
        message.setVisibility(View.GONE);
        action.setVisibility(View.GONE);
        list.setVisibility(View.VISIBLE);
        rows.notifyDataSetChanged();
        list.setSelection(s.scroll);
    }

    private void tapped(int pos) {
        Screen s = top();
        if (pos == s.items.size()) { load(s, s.next); return; }
        PlexApi.Item it = s.items.get(pos);
        if (it.video) {
            VideoActivity.next = it;
            startActivity(new Intent(this, VideoActivity.class));
            return;
        }
        if (!it.isTrack()) { openScreen(it.title, it.path); return; }
        ArrayList<PlexApi.Item> q = new ArrayList<PlexApi.Item>();
        int at = 0;
        for (PlexApi.Item x : s.items) if (x.isTrack()) { if (x == it) at = q.size(); q.add(x); }
        PlayerService.play(this, q, at);
    }

    @Override public void onBackPressed() {
        if (stack.size() > 1) {
            jobId++;
            stack.remove(stack.size() - 1);
            Screen s = top();
            if (s.items.isEmpty()) load(s, 0); else showList(s);
        } else moveTaskToBack(true);
    }

    // ---- background work ----

    private void run(final Job job, final Done done) {
        final int mine = ++jobId;
        new Thread() { @Override public void run() {
            Object r = null; Throwable err = null;
            try { r = job.run(); } catch (Exception e) { err = e; } catch (LinkageError e) { err = e; }
            final Object result = r; final Throwable error = err;
            ui.post(new Runnable() { public void run() {
                if (dead || mine != jobId) return;
                if (error == null) done.ok(result); else failed(error);
            } });
        } }.start();
    }

    private void failed(Throwable e) {
        final boolean signedOut = e instanceof PlexApi.HttpError && ((PlexApi.HttpError) e).status == 401;
        if (signedOut) prefs.edit().remove("token").commit();
        if (PlayerService.api != null) PlayerService.api.base = null;   // the address may have changed
        show(signedOut ? "Plex signed this app out."
                : "Couldn't reach Plex.\n" + e.getClass().getSimpleName() + ": " + e.getMessage(),
                signedOut ? "Sign in" : "Try again", new Runnable() { public void run() { start(); } });
    }

    // ---- views ----

    private void show(String text, String button, final Runnable onTap) {
        list.setVisibility(View.GONE);
        message.setVisibility(View.VISIBLE);
        message.setText(text);
        action.setVisibility(button == null ? View.GONE : View.VISIBLE);
        action.setText(button);
        action.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { if (onTap != null) onTap.run(); } });
    }

    private final BaseAdapter rows = new BaseAdapter() {
        public int getCount() { return stack.isEmpty() ? 0 : top().items.size() + (top().next >= 0 ? 1 : 0); }
        public Object getItem(int i) { return i; }
        public long getItemId(int i) { return i; }
        public View getView(int i, View old, ViewGroup parent) {
            TextView v = old == null ? text(24) : (TextView) old;
            v.setMinHeight(dp(68));
            v.setGravity(Gravity.CENTER_VERTICAL);
            v.setMaxLines(2);
            if (i == top().items.size()) { v.setText("More…"); return v; }
            PlexApi.Item it = top().items.get(i);
            v.setText(it.subtitle.length() == 0 ? it.title : it.title + "\n" + it.subtitle);
            return v;
        }
    };

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);
        header = text(22);
        header.setSingleLine();
        header.setTextColor(Color.rgb(229, 160, 13));
        root.addView(header);
        message = text(24);
        message.setGravity(Gravity.CENTER);
        root.addView(message, new LinearLayout.LayoutParams(-1, 0, 1));
        action = button("", null);
        root.addView(action, new LinearLayout.LayoutParams(-1, dp(68)));
        list = new ListView(this);
        list.setAdapter(rows);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> a, View v, int pos, long id) { tapped(pos); } });
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(Color.rgb(30, 30, 30));
        now = text(18);
        now.setMaxLines(2);
        bar.addView(now, new LinearLayout.LayoutParams(0, -2, 1));
        bar.addView(button("Prev", new View.OnClickListener() { public void onClick(View v) { media(-1); } }),
                new LinearLayout.LayoutParams(dp(96), dp(72)));
        playPause = button("Play", new View.OnClickListener() { public void onClick(View v) { media(0); } });
        bar.addView(playPause, new LinearLayout.LayoutParams(dp(110), dp(72)));
        bar.addView(button("Next", new View.OnClickListener() { public void onClick(View v) { media(1); } }),
                new LinearLayout.LayoutParams(dp(96), dp(72)));
        root.addView(bar);
        setContentView(root);
    }

    private void media(int by) {
        PlayerService p = PlayerService.instance;
        if (p == null || p.current() == null) return;
        if (by == 0) p.toggle(); else p.skip(by);
    }

    @Override public boolean onKeyDown(int key, KeyEvent e) {
        if (key == KeyEvent.KEYCODE_MEDIA_NEXT) { media(1); return true; }
        if (key == KeyEvent.KEYCODE_MEDIA_PREVIOUS) { media(-1); return true; }
        if (key == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) { media(0); return true; }
        return super.onKeyDown(key, e);
    }

    @Override public void onPlayerChanged() {
        PlayerService p = PlayerService.instance;
        PlexApi.Item t = p == null ? null : p.current();
        now.setText(t == null ? "Nothing playing"
                : t.title + "\n" + (p.status.length() > 0 ? p.status : t.subtitle));
        playPause.setText(p != null && p.isPlaying() ? "Pause" : "Play");
    }

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private TextView text(int sp) {
        TextView v = new TextView(this);
        v.setTextSize(sp);
        v.setTextColor(Color.WHITE);
        v.setPadding(dp(16), dp(8), dp(16), dp(8));
        return v;
    }
    private Button button(String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s); b.setTextSize(20); b.setOnClickListener(l);
        return b;
    }
}
