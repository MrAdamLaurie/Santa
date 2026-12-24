package com.hondaplex.audio;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.IBinder;
import android.os.PowerManager;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Plays the queue. All methods run on the main thread. */
public class PlayerService extends Service implements AudioManager.OnAudioFocusChangeListener {
    interface Listener { void onPlayerChanged(); }

    static PlexApi api;
    static Listener listener;
    static PlayerService instance;
    private static List<PlexApi.Item> queue = new ArrayList<PlexApi.Item>();
    private static int index;

    String status = "";
    private MediaPlayer player;
    private boolean prepared, wantPlay, resumeOnFocus;
    private int failures;
    private StreamProxy proxy;
    private AudioManager audio;

    static void play(Context c, List<PlexApi.Item> tracks, int at) {
        queue = tracks; index = at;
        c.startService(new Intent(c, PlayerService.class));
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        instance = this;
        audio = (AudioManager) getSystemService(AUDIO_SERVICE);
    }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        if (api == null || queue.isEmpty()) { stopSelf(); return START_NOT_STICKY; }
        failures = 0;
        if (audio.requestAudioFocus(this, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
                != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            release(); wantPlay = false;
            say("The car didn't give this app the speakers");
            return START_NOT_STICKY;
        }
        load(false);
        return START_NOT_STICKY;
    }

    PlexApi.Item current() { return queue.isEmpty() ? null : queue.get(index); }
    boolean isPlaying() { return wantPlay; }

    void toggle() {
        resumeOnFocus = false;
        if (wantPlay) { pause(); return; }
        if (audio.requestAudioFocus(this, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
                == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) resume();
    }

    void skip(int by) {
        int to = index + by;
        if (to < 0) to = 0;
        if (to >= queue.size()) { release(); wantPlay = false; say("End of list"); return; }
        index = to;
        load(false);
    }

    private void pause() {
        wantPlay = false;
        if (prepared) player.pause();
        say("Paused");
    }

    private void resume() {
        wantPlay = true;
        if (player == null) { failures = 0; load(false); return; }
        if (prepared) { player.start(); say(""); } else say("Loading…");
    }

    private void load(boolean forceConvert) {
        release();
        wantPlay = true;
        final PlexApi.Item t = current();
        final boolean convert = forceConvert || !PlexApi.playsDirectly(t);
        startForeground(1, notification(t));
        say("Loading…");
        final MediaPlayer mp = new MediaPlayer();
        player = mp;
        mp.setAudioStreamType(AudioManager.STREAM_MUSIC);
        mp.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK);
        mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
            @Override public void onPrepared(MediaPlayer m) {
                if (m != player) return;
                prepared = true; failures = 0;
                if (wantPlay) { m.start(); say(""); }
            }
        });
        mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
            @Override public void onCompletion(MediaPlayer m) { if (m == player) skip(1); }
        });
        mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
            @Override public boolean onError(MediaPlayer m, int what, int extra) {
                if (m == player) failed(convert);
                return true;
            }
        });
        try {
            if (proxy == null) proxy = new StreamProxy(api);
            mp.setDataSource(proxy.publish(api.streamUrl(t, convert)));
            mp.prepareAsync();
        } catch (IOException e) { failed(convert); }
    }

    /** Try a converted copy, then the next track; stop after three tracks in a row fail. */
    private void failed(boolean wasConverted) {
        if (!wasConverted) { load(true); return; }
        if (++failures < 3 && index + 1 < queue.size()) { skip(1); return; }
        release(); wantPlay = false;
        say("Can't play. Check the car's internet connection.");
    }

    private void release() {
        prepared = false;
        if (player != null) { player.release(); player = null; }
    }

    private void say(String s) { status = s; if (listener != null) listener.onPlayerChanged(); }

    private Notification notification(PlexApi.Item t) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), 0);
        return new Notification.Builder(this).setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(t.title).setContentText(t.subtitle).setContentIntent(open).build();
    }

    @Override public void onAudioFocusChange(int f) {
        if (f == AudioManager.AUDIOFOCUS_GAIN) {
            if (resumeOnFocus) { resumeOnFocus = false; resume(); }
        } else if (wantPlay) {        // a call, reverse camera, navigation, or another source
            resumeOnFocus = f != AudioManager.AUDIOFOCUS_LOSS;
            pause();
        }
    }

    @Override public void onDestroy() {
        release();
        audio.abandonAudioFocus(this);
        if (proxy != null) proxy.close();
        instance = null;
    }
}
