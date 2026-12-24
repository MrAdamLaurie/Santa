package com.hondaplex.audio;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import java.io.IOException;

/** Full-screen video, shown only while ParkGuard says the car is standing still. */
public class VideoActivity extends Activity implements SurfaceHolder.Callback, LocationListener,
        AudioManager.OnAudioFocusChangeListener {
    static PlexApi.Item next;                       // set by MainActivity before starting this
    private static final ParkGuard guard = new ParkGuard();   // static: leaving and returning doesn't reset it

    private final Handler ui = new Handler();
    private PlexApi api;
    private PlexApi.Item item;
    private String session;
    private StreamProxy proxy;
    private MediaPlayer player;
    private AudioManager audio;
    private LocationManager gps;
    private SurfaceView surface;
    private FrameLayout root;
    private LinearLayout bar;
    private TextView message, clock;
    private Button playPause;
    private SeekBar seek;
    private boolean guarded, hasSurface, prepared, wantPlay = true, dragging;
    private int position, ticks;
    private long hideAt;
    private String error;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        api = PlayerService.api; item = next;
        if (api == null || api.base == null || item == null) { finish(); return; }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN
                | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        gps = (LocationManager) getSystemService(LOCATION_SERVICE);
        // The car is always guarded, as is any other old device with GPS, in case it is a head unit too.
        // Phones and tablets on Android 6 or later are not.
        guarded = "MY16ADA".equals(Build.MODEL) || Build.VERSION.SDK_INT < 23 && gps.getAllProviders().contains(LocationManager.GPS_PROVIDER);
        position = item.viewOffset;
        buildUi();
    }

    @Override protected void onResume() {
        super.onResume();
        if (item == null || api == null) return;
        if (guarded && gps.getAllProviders().contains(LocationManager.GPS_PROVIDER))
            gps.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, this);
        showBar();
        tick.run();
    }

    @Override protected void onPause() {
        super.onPause();
        ui.removeCallbacksAndMessages(null);
        if (gps != null) gps.removeUpdates(this);
        stop();
        wantPlay = false;
        if (audio != null) audio.abandonAudioFocus(this);
    }

    @Override protected void onDestroy() {
        if (proxy != null) proxy.close();
        super.onDestroy();
    }

    // ---- the lock, checked twice a second ----

    private final Runnable tick = new Runnable() { public void run() {
        long now = SystemClock.elapsedRealtime();
        long wait = guarded ? guard.waitMs(now) : 0;
        if (wait > 0) {
            if (player != null) stop();
            // After the car moves, someone has to press Play again.
            if (guarded && guard.hasSpeed(now) && wait > ParkGuard.FIRST_WAIT) wantPlay = false;
            say(!guard.hasSpeed(now) ? "Video works only while parked.\nWaiting for GPS…"
                    : "Video works only while parked.\nReady in " + (wait + 999) / 1000 + " s");
        } else if (error != null) say(error);
        else if (player == null && wantPlay && hasSurface) load();
        else if (player == null) say("Press Play");
        else if (!prepared) say("Loading…");
        else {
            message.setVisibility(View.GONE);
            position = player.getCurrentPosition();
            if (++ticks % 20 == 0) report(player.isPlaying() ? "playing" : "paused");
        }
        playPause.setText(wantPlay ? "Pause" : "Play");
        if (!dragging) seek.setProgress(position / 1000);
        clock.setText(time(dragging ? seek.getProgress() * 1000 : position) + " / " + time(item.duration));
        if (prepared && wantPlay && now > hideAt) bar.setVisibility(View.GONE);
        ui.postDelayed(this, 500);
    } };

    @Override public void onLocationChanged(Location l) {
        if (l.hasSpeed()) guard.onSpeed(l.getSpeed(), SystemClock.elapsedRealtime());
    }
    @Override public void onStatusChanged(String p, int s, Bundle b) { }
    @Override public void onProviderEnabled(String p) { }
    @Override public void onProviderDisabled(String p) { }

    // ---- playback ----

    private void load() {
        if (audio.requestAudioFocus(this, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
                != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            fail("The car didn't give this app the speakers"); return;
        }
        prepared = false;
        session = java.util.UUID.randomUUID().toString();
        final MediaPlayer mp = new MediaPlayer();
        player = mp;
        mp.setAudioStreamType(AudioManager.STREAM_MUSIC);
        mp.setDisplay(surface.getHolder());
        mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() { public void onPrepared(MediaPlayer m) {
            if (m != player) return;
            prepared = true;
            fit(m.getVideoWidth(), m.getVideoHeight());
            m.start();
            if (position > 0) m.seekTo(position);
            if (!wantPlay) m.pause();
            showBar();
        } });
        mp.setOnVideoSizeChangedListener(new MediaPlayer.OnVideoSizeChangedListener() {
            public void onVideoSizeChanged(MediaPlayer m, int w, int h) { if (m == player) fit(w, h); } });
        mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() { public void onCompletion(MediaPlayer m) {
            if (m != player) return;
            position = item.duration;
            finish();
        } });
        mp.setOnErrorListener(new MediaPlayer.OnErrorListener() { public boolean onError(MediaPlayer m, int what, int x) {
            if (m == player) fail("Can't play this video (" + what + ", " + x + ").\nPress Play to try again.");
            return true;
        } });
        try {
            if (proxy == null) proxy = new StreamProxy(api);
            mp.setDataSource(proxy.publish(api.videoUrl(item, session)));
            mp.prepareAsync();
        } catch (IOException e) { fail("Can't play: " + e.getMessage()); }
    }

    private void fail(String why) { stop(); wantPlay = false; error = why; showBar(); }

    private void stop() {
        if (player == null) return;
        item.viewOffset = position;
        report("stopped");
        prepared = false;
        player.release();
        player = null;
        showBar();
    }

    /** Saves the position in Plex and keeps, or ends, the server's conversion. Failure is harmless. */
    private void report(final String state) {
        final int at = position; final String s = session;
        new Thread() { @Override public void run() { api.report(item, s, state, at); } }.start();
    }

    private void toggle() {
        wantPlay = !wantPlay;
        error = null;
        if (prepared) { if (wantPlay) player.start(); else player.pause(); }
        showBar();
    }

    private void jump(int to) {
        position = Math.max(0, Math.min(to, Math.max(0, item.duration - 2000)));
        if (prepared) player.seekTo(position);
        showBar();
    }

    @Override public void onAudioFocusChange(int f) {
        if (f < 0 && wantPlay) toggle();            // a call or another source: stay paused until Play
    }

    @Override public void surfaceCreated(SurfaceHolder h) { hasSurface = true; }
    @Override public void surfaceChanged(SurfaceHolder h, int f, int w, int ht) { }
    @Override public void surfaceDestroyed(SurfaceHolder h) { hasSurface = false; stop(); }

    // ---- views ----

    private void fit(int w, int h) {
        if (w <= 0 || h <= 0 || root.getWidth() == 0) return;
        float k = Math.min(root.getWidth() / (float) w, root.getHeight() / (float) h);
        surface.setLayoutParams(new FrameLayout.LayoutParams(Math.round(w * k), Math.round(h * k), Gravity.CENTER));
    }

    private void say(String s) { message.setText(s); message.setVisibility(View.VISIBLE); }
    private void showBar() { hideAt = SystemClock.elapsedRealtime() + 5000; bar.setVisibility(View.VISIBLE); }

    private static String time(int ms) {
        int s = ms / 1000;
        return String.format("%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60);
    }

    private void buildUi() {
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            if (bar.getVisibility() == View.VISIBLE) bar.setVisibility(View.GONE); else showBar(); } });
        surface = new SurfaceView(this);
        surface.getHolder().addCallback(this);
        root.addView(surface, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        message = new TextView(this);
        message.setTextSize(24); message.setTextColor(Color.WHITE);
        message.setBackgroundColor(Color.BLACK);    // opaque, so no frozen frame shows behind it
        message.setGravity(Gravity.CENTER);
        root.addView(message, new FrameLayout.LayoutParams(-1, -1));

        bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(Color.argb(200, 20, 20, 20));
        add(button("-30", new Runnable() { public void run() { jump(position - 30000); } }));
        playPause = button("Pause", new Runnable() { public void run() { toggle(); } });
        add(playPause);
        add(button("+30", new Runnable() { public void run() { jump(position + 30000); } }));
        seek = new SeekBar(this);
        seek.setMax(item.duration / 1000);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean user) { if (user) showBar(); }
            public void onStartTrackingTouch(SeekBar s) { dragging = true; }
            public void onStopTrackingTouch(SeekBar s) { dragging = false; jump(s.getProgress() * 1000); }
        });
        bar.addView(seek, new LinearLayout.LayoutParams(0, -2, 1));
        clock = new TextView(this);
        clock.setTextSize(16); clock.setTextColor(Color.WHITE);
        bar.addView(clock);
        add(button("Close", new Runnable() { public void run() { finish(); } }));
        root.addView(bar, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        setContentView(root);
    }

    private void add(Button b) { bar.addView(b, new LinearLayout.LayoutParams(-2, dp(72))); }
    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private Button button(String s, final Runnable r) {
        Button b = new Button(this);
        b.setText(s); b.setTextSize(18);
        b.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
        return b;
    }
}
