package com.jxnuhxh.mahjong;

import android.Manifest;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.os.Build;
import android.os.Process;
import android.os.SystemClock;
import android.view.View;

import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.ArrayBlockingQueue;

import okhttp3.WebSocket;
import okio.ByteString;

import static com.jxnuhxh.mahjong.VoiceCodec.FRAME_BYTES;
import static com.jxnuhxh.mahjong.VoiceCodec.PCM_BYTES;
import static com.jxnuhxh.mahjong.VoiceCodec.RATE;

final class TableVoice {
    private static final int PCM = AudioFormat.ENCODING_PCM_16BIT;
    private final MainActivity host;
    private final View table;
    private final Speaker[] speakers = new Speaker[4];
    private final boolean[] muted = new boolean[4];
    private final long[] talkingUntil = new long[4];
    private WebSocket connection;
    private volatile Thread mic;
    private int me;
    private boolean listening;

    TableVoice(MainActivity host, View table) {
        this.host = host;
        this.table = table;
    }

    synchronized void connect(WebSocket ws, int seat, boolean listen) {
        if (connection != ws) stopMic();
        if (connection != ws || listening && !listen) {
            for (int i = 0; i < 4; i++) stopSpeaker(i);
        }
        connection = ws;
        me = seat;
        listening = listen;
    }

    synchronized void reset() {
        connect(null, -1, false);
        Arrays.fill(muted, false);
    }

    boolean micOn() { return mic != null; }
    boolean muted(int seat) { return muted[seat]; }

    synchronized boolean talking(int seat) {
        return talkingUntil[seat] > SystemClock.uptimeMillis();
    }

    private synchronized void speaking(int seat) {
        long now = SystemClock.uptimeMillis();
        if (talkingUntil[seat] > now + 200) return;
        talkingUntil[seat] = now + 400;
        table.postInvalidate();
        table.postInvalidateDelayed(410);
    }

    synchronized void mute(int seat, String name) {
        if (!listening) {
            host.toast("请在声音设置中开启收听同桌语音");
            return;
        }
        muted[seat] = !muted[seat];
        if (muted[seat]) stopSpeaker(seat);
        host.toast((muted[seat] ? "已静音" : "恢复收听") + name + "家");
        table.invalidate();
    }

    synchronized void startMic() {
        if (mic != null) return;
        if (connection == null) {
            host.toast("请先开启声音并确认当前没有其他通话");
        } else if (host.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            host.askMic();
        } else {
            WebSocket ws = connection;
            int seat = me;
            mic = new Thread(() -> record(ws, seat), "mahjong-mic");
            mic.start();
        }
        table.invalidate();
    }

    synchronized void stopMic() {
        if (mic != null) {
            mic.interrupt();
            mic = null;
            talkingUntil[me] = 0;
            table.postInvalidate();
        }
    }

    private void record(WebSocket ws, int seat) {
        Thread self = Thread.currentThread();
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
        int mono = AudioFormat.CHANNEL_IN_MONO;
        AudioRecord input = null;
        AcousticEchoCanceler echo = null;
        try (VoiceCodec codec = new VoiceCodec(true)) {
            if (mic != self || host.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
                return;
            int size = Math.max(PCM_BYTES * 4, AudioRecord.getMinBufferSize(RATE, mono, PCM));
            input = new AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, RATE, mono, PCM, size);
            if (AcousticEchoCanceler.isAvailable()) {
                echo = AcousticEchoCanceler.create(input.getAudioSessionId());
                if (echo != null) echo.setEnabled(true);
            }
            input.startRecording();
            if (input.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) return;
            byte[] pcm = new byte[PCM_BYTES];
            int tail = 0;
            while (mic == self) {
                if (input.read(pcm, 0, pcm.length) != pcm.length) break;
                // 停顿后不发送静音。保留 300ms 尾音，避免截断短句。
                for (int i = 0; i < pcm.length; i += 2) {
                    if (Math.abs((pcm[i+1] << 8) | (pcm[i] & 255)) > 320) {
                        tail = 15;
                        break;
                    }
                }
                if (tail == 0) continue;
                tail--;
                codec.process(pcm, 0, frame -> {
                    if (frame.remaining() != FRAME_BYTES || frame.get(frame.position()) != 0x44)
                        throw new IllegalStateException();
                    synchronized (TableVoice.this) {
                        if (mic == self && ws.queueSize() < FRAME_BYTES * 5 && ws.send(ByteString.of(frame)))
                            speaking(seat);
                    }
                });
            }
        } catch (IOException | RuntimeException ignored) {
            // 权限被撤回、麦克风被占用或设备缺少编解码器，均只退出语音。
        } finally {
            if (echo != null) echo.release();
            if (input != null) input.release();
            table.post(() -> {
                if (mic != self) return;
                stopMic();
                host.toast("开麦失败，请检查麦克风权限或占用情况");
            });
        }
    }

    synchronized void receive(WebSocket ws, ByteString packet) {
        if (ws != connection || !listening || packet.size() != FRAME_BYTES + 1 || packet.getByte(1) != 0x44) return;
        int seat = packet.getByte(0);
        if (seat < 0 || seat >= 4 || seat == me || muted[seat]) return;
        if (speakers[seat] == null) {
            speakers[seat] = new Speaker(seat);
            speakers[seat].start();
        }
        ArrayBlockingQueue<ByteString> frames = speakers[seat].frames;
        if (!frames.offer(packet)) {
            frames.poll();
            frames.offer(packet);
        }
        speaking(seat);
    }

    private void stopSpeaker(int seat) {
        if (speakers[seat] != null) speakers[seat].interrupt();
        speakers[seat] = null;
        talkingUntil[seat] = 0;
    }

    // 三个对手各自解码，由 Android 混音。队列只容纳最近一小段，不积压通话。
    private final class Speaker extends Thread {
        final int seat;
        final ArrayBlockingQueue<ByteString> frames = new ArrayBlockingQueue<>(5);

        Speaker(int seat) {
            super("mahjong-speaker-" + seat);
            this.seat = seat;
        }

        @Override public void run() {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
            AudioTrack output = null;
            try (VoiceCodec codec = new VoiceCodec(false)) {
                int mono = AudioFormat.CHANNEL_OUT_MONO;
                AudioAttributes.Builder attrs = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH);
                if (Build.VERSION.SDK_INT >= 29) attrs.setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_NONE);
                AudioFormat format = new AudioFormat.Builder().setSampleRate(RATE).setChannelMask(mono).setEncoding(PCM).build();
                int size = Math.max(PCM_BYTES * 3, AudioTrack.getMinBufferSize(RATE, mono, PCM));
                AudioTrack track = new AudioTrack.Builder().setAudioAttributes(attrs.build()).setAudioFormat(format)
                        .setBufferSizeInBytes(size).setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY).build();
                output = track;
                track.play();
                while (!isInterrupted()) {
                    codec.process(frames.take().toByteArray(), 1, pcm -> {
                        if (!isInterrupted() && track.write(pcm, pcm.remaining(), AudioTrack.WRITE_BLOCKING) < 0)
                            throw new IllegalStateException();
                    });
                }
            } catch (InterruptedException ignored) {
                interrupt();
            } catch (IOException | RuntimeException e) {
                synchronized (TableVoice.this) {
                    if (speakers[seat] == this) {
                        speakers[seat] = null;
                        talkingUntil[seat] = 0;
                        muted[seat] = true;
                        table.post(() -> host.toast("语音播放失败，点对方头像可重试"));
                        table.postInvalidate();
                    }
                }
            } finally {
                if (output != null) {
                    if (output.getState() == AudioTrack.STATE_INITIALIZED) output.pause();
                    output.release();
                }
            }
        }
    }
}
