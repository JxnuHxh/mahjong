package com.jxnuhxh.mahjong;

import android.media.MediaCodec;
import android.media.MediaFormat;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.function.Consumer;

// 系统 AMR-WB，每帧 20ms，单声道 PCM16 的 640 字节压成 61 字节。
final class VoiceCodec implements AutoCloseable {
    static final int RATE = 16000, PCM_BYTES = 640, FRAME_BYTES = 61;
    private static final String MIME = MediaFormat.MIMETYPE_AUDIO_AMR_WB;
    private final MediaCodec codec;
    private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
    private long timeUs;

    VoiceCodec(boolean encode) throws IOException {
        MediaFormat format = MediaFormat.createAudioFormat(MIME, RATE, 1);
        if (encode) format.setInteger(MediaFormat.KEY_BIT_RATE, 23850);
        codec = encode ? MediaCodec.createEncoderByType(MIME) : MediaCodec.createDecoderByType(MIME);
        try {
            codec.configure(format, null, null, encode ? MediaCodec.CONFIGURE_FLAG_ENCODE : 0);
            codec.start();
        } catch (RuntimeException e) {
            codec.release();
            throw e;
        }
    }

    void process(byte[] frame, int offset, Consumer<ByteBuffer> output) {
        int index = codec.dequeueInputBuffer(8000);
        if (index >= 0) {
            int length = frame.length - offset;
            codec.getInputBuffer(index).put(frame, offset, length);
            codec.queueInputBuffer(index, 0, length, timeUs, 0);
            timeUs += 20000;
        }
        long wait = 8000;
        while ((index = codec.dequeueOutputBuffer(info, wait)) != MediaCodec.INFO_TRY_AGAIN_LATER) {
            if (index < 0) continue;
            try {
                if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0)
                    output.accept(codec.getOutputBuffer(index));
            } finally {
                codec.releaseOutputBuffer(index, false);
            }
            wait = 0;
        }
    }

    @Override public void close() {
        codec.release();
    }
}
