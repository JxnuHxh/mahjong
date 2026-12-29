package com.jxnuhxh.mahjong;

import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.SoundPool;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;

final class GameAudio {
    // 顺序与牌值一致，最后三个为碰、杠、自摸。
    private static final int[] CLIPS = {
            R.raw.call_00, R.raw.call_01, R.raw.call_02, R.raw.call_03, R.raw.call_04, R.raw.call_05,
            R.raw.call_06, R.raw.call_07, R.raw.call_08, R.raw.call_09, R.raw.call_10, R.raw.call_11,
            R.raw.call_12, R.raw.call_13, R.raw.call_14, R.raw.call_15, R.raw.call_16, R.raw.call_17,
            R.raw.call_18, R.raw.call_19, R.raw.call_20, R.raw.call_21, R.raw.call_22, R.raw.call_23,
            R.raw.call_24, R.raw.call_25, R.raw.call_26, R.raw.call_27, R.raw.call_28, R.raw.call_29,
            R.raw.call_30
    };
    private final MainActivity activity;
    private final SharedPreferences prefs;
    private final AudioManager manager;
    private final AudioFocusRequest focus;
    private final SoundPool pool, music;
    private final Handler cues = new Handler(Looper.getMainLooper());
    private AlertDialog panel;
    private int turnSeconds = -1;
    private final int[] calls = new int[CLIPS.length];
    private final int[] phrases;
    private final Runnable playPhrase = this::playPhrase;
    private int pendingPhrase, phraseStream;
    private long nextPhrase;
    private final int drop, select, stack, deal, chime, win;
    private boolean foreground, focused, ducked;
    private int theme, loop;
    private long nextVoice;

    GameAudio(MainActivity activity) {
        this.activity = activity;
        prefs = activity.getSharedPreferences("audio", 0);
        if (!prefs.contains("quick")) prefs.edit().putBoolean("quick", on("voice")).apply();
        manager = activity.getSystemService(AudioManager.class);
        AudioAttributes attrs = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attrs).setOnAudioFocusChangeListener(change -> {
                    if (foreground) setFocus(change == AudioManager.AUDIOFOCUS_GAIN);
                }).build();
        // 48 秒单声道按 10 kHz 解码后约 960 KB，整段常驻，循环不用重新寻址。
        music = new SoundPool.Builder().setMaxStreams(1).setAudioAttributes(attrs).build();
        music.setOnLoadCompleteListener((p, id, status) -> {
            if (status == 0) {
                theme = id;
                updateMusic();
            }
        });
        music.load(activity, R.raw.bay_loop, 1);
        pool = new SoundPool.Builder().setMaxStreams(6).setAudioAttributes(attrs).build();
        drop = load(R.raw.drop_tile);
        select = load(R.raw.select_tile);
        deal = load(R.raw.deal);
        stack = load(R.raw.stack);
        chime = load(R.raw.chime);
        win = load(R.raw.win);
        phrases = new int[]{load(R.raw.quick_0), load(R.raw.quick_1), load(R.raw.quick_2), load(R.raw.quick_3)};
        // 优先加载自摸、杠、碰和设置页试听用的红中。
        for (int i = calls.length - 1; i >= 0; i--) calls[i] = load(CLIPS[i]);
    }

    private int load(int resource) {
        return pool.load(activity, resource, 1);
    }

    void settings() {
        String[] keys = {"music", "effects", "voice", "quick", "listen"};
        String[] labels = {"背景音乐", "落牌和提示音", "普通话报牌", "快捷语音", "收听同桌语音"};
        LinearLayout options = new LinearLayout(activity);
        options.setOrientation(LinearLayout.VERTICAL);
        float dp = activity.getResources().getDisplayMetrics().density;
        options.setPadding(Math.round(18*dp), 0, Math.round(18*dp), 0);
        for (int i = 0; i < keys.length; i++) {
            String key = keys[i];
            CheckBox box = new CheckBox(activity);
            box.setText(labels[i]);
            box.setTextSize(17);
            box.setChecked(on(key));
            box.setOnCheckedChangeListener((b, checked) -> {
                prefs.edit().putBoolean(key, checked).apply();
                if (!key.equals("music") && !key.equals("listen")) clear();
                activate(foreground);
                if (!checked) return;
                if (key.equals("effects")) effect(drop, .85f, 0);
                if (key.equals("voice")) speak(27, 0);
                if (key.equals("quick")) quick(TableChat.QUICK[2]);
            });
            options.addView(box, -1, Math.round(40*dp));
        }
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(options);
        panel = new AlertDialog.Builder(activity).setTitle(settingsTitle()).setView(scroll)
                .setOnDismissListener(d -> panel = null).setPositiveButton("完成", null).show();
    }

    private String settingsTitle() {
        return turnSeconds > 0 ? "声音设置  ·  轮到你 " + turnSeconds + " 秒" : "声音设置";
    }

    void updateTurn(int seconds) {
        turnSeconds = seconds;
        if (panel != null) panel.setTitle(settingsTitle());
    }

    boolean on(String key) {
        return prefs.getBoolean(key, true);
    }

    boolean focused() { return foreground && focused; }

    void activate(boolean active) {
        foreground = active;
        if (active && (on("music") || on("effects") || on("voice") || on("quick") || on("listen"))) {
            setFocus(focused || manager.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED);
        } else {
            setFocus(false);
            manager.abandonAudioFocusRequest(focus);
        }
    }

    private void setFocus(boolean value) {
        focused = value;
        activity.syncVoice();
        if (!focused) clear();
        updateMusic();
    }

    private void updateMusic() {
        if (theme == 0) return;
        if (!focused || !on("music")) {
            if (loop != 0) music.pause(loop);
        } else if (loop == 0) {
            loop = music.play(theme, .22f, .22f, 1, -1, 1);
        } else music.resume(loop);
    }

    private void volume() {
        float v = ducked ? .10f : .22f;
        if (loop != 0) music.setVolume(loop, v, v);
    }

    void clear() {
        cues.removeCallbacksAndMessages(null);
        pool.autoPause();
        nextVoice = nextPhrase = 0;
        phraseStream = 0;
        ducked = false;
        volume();
    }

    void release() {
        if (panel != null) panel.dismiss();
        activate(false);
        pool.release();
        music.release();
    }

    private void effect(int sample, float gain, int delay) {
        if (focused && on("effects"))
            cues.postDelayed(() -> pool.play(sample, gain, gain, 1, 0, 1), delay);
    }

    // 连续出牌时只排队人声，落牌音和画面保持同步。
    private void speak(int index, int delay) {
        if (!focused || !on("voice")) return;
        long at = Math.max(nextVoice, SystemClock.uptimeMillis() + delay);
        nextVoice = at + (index == 28 || index == 29 ? 560 : 690);
        cues.postAtTime(() -> {
            if (phraseStream != 0) pool.stop(phraseStream);
            phraseStream = 0;
            nextPhrase = 0;
            pool.play(calls[index], .96f, .96f, 2, 0, 1);
            duck(nextVoice);
        }, at);
    }

    // 同桌连续发消息时只留最近一句待播，先念完已排队的牌。
    void quick(String text) {
        if (!focused || !on("quick")) return;
        for (int i = 0; i < phrases.length; i++) {
            if (!TableChat.QUICK[i].equals(text)) continue;
            pendingPhrase = phrases[i];
            cues.removeCallbacks(playPhrase);
            cues.postDelayed(playPhrase, 100);
            return;
        }
    }

    private void playPhrase() {
        long now = SystemClock.uptimeMillis();
        long at = Math.max(nextVoice, nextPhrase);
        if (at > now) {
            cues.postAtTime(playPhrase, at);
            return;
        }
        phraseStream = pool.play(pendingPhrase, .82f, .82f, 2, 0, 1);
        nextPhrase = now + 1000;
        duck(nextPhrase);
    }

    private void duck(long until) {
        ducked = true;
        volume();
        cues.postAtTime(() -> {
            if (SystemClock.uptimeMillis() >= Math.max(nextVoice, nextPhrase)) {
                ducked = false;
                volume();
            }
        }, until);
    }

    void select() { effect(select, .42f, 0); }
    void prompt() { effect(chime, .50f, 0); }
    void deal() { effect(deal, .74f, 90); }

    void discard(int tile) {
        effect(drop, .86f, 245);
        speak(tile, 330);
    }

    void meld(boolean peng) {
        effect(stack, .61f, 80);
        speak(peng ? 28 : 29, 165);
    }

    void win(int codes) {
        speak(30, 35);
        effect(win, .66f, 350 + 110*codes);
    }
}
