package com.alonmeller.petakol;

import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Converts any audio (or video) file the phone can play — m4a, mp3, WhatsApp ogg/opus, wav,
 * flac, mp4… — into the app's 16 kHz mono format, on the phone.
 */
public class AudioImporter {

    public interface Listener {
        /** percent 0..100; return false to stop. */
        boolean onProgress(int percent);
    }

    /** Returns the duration in ms of the converted audio. */
    public static long convert(File src, File dst, Listener listener) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        ex.setDataSource(src.getAbsolutePath());
        int track = -1;
        MediaFormat fmt = null;
        for (int i = 0; i < ex.getTrackCount(); i++) {
            MediaFormat f = ex.getTrackFormat(i);
            String mime = f.getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith("audio/")) {
                track = i;
                fmt = f;
                break;
            }
        }
        if (track < 0) {
            ex.release();
            throw new Exception("לא נמצא שמע בקובץ");
        }
        ex.selectTrack(track);
        long durationUs = fmt.containsKey(MediaFormat.KEY_DURATION) ? fmt.getLong(MediaFormat.KEY_DURATION) : 0;

        MediaCodec codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME));
        codec.configure(fmt, null, null, 0);
        codec.start();

        Resampler rs = null;
        long written = 0;
        int lastPct = -1;
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        boolean inputDone = false, outputDone = false;
        int channels = fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 1;
        int rate = fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE) ? fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 44100;
        int encoding = AudioFormat.ENCODING_PCM_16BIT;

        try (BufferedOutputStream out = new BufferedOutputStream(new FileOutputStream(dst), 256 * 1024)) {
            while (!outputDone) {
                if (!inputDone) {
                    int in = codec.dequeueInputBuffer(10000);
                    if (in >= 0) {
                        ByteBuffer buf = codec.getInputBuffer(in);
                        int n = ex.readSampleData(buf, 0);
                        if (n < 0) {
                            codec.queueInputBuffer(in, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            codec.queueInputBuffer(in, 0, n, ex.getSampleTime(), 0);
                            ex.advance();
                        }
                    }
                }
                int outIdx = codec.dequeueOutputBuffer(info, 10000);
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = codec.getOutputFormat();
                    channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    if (of.containsKey(MediaFormat.KEY_PCM_ENCODING)) encoding = of.getInteger(MediaFormat.KEY_PCM_ENCODING);
                    rs = null;
                } else if (outIdx >= 0) {
                    if (info.size > 0) {
                        if (rs == null) rs = new Resampler(rate, Transcriber.RATE);
                        ByteBuffer ob = codec.getOutputBuffer(outIdx);
                        ob.position(info.offset);
                        ob.limit(info.offset + info.size);
                        ob.order(ByteOrder.LITTLE_ENDIAN);
                        float[] mono = toMono(ob, encoding, channels);
                        written += rs.process(mono, out);
                        if (durationUs > 0) {
                            int pct = (int) Math.min(99, 100 * info.presentationTimeUs / durationUs);
                            if (pct != lastPct) {
                                lastPct = pct;
                                if (!listener.onProgress(pct)) throw new InterruptedException();
                            }
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true;
                }
            }
        } finally {
            try { codec.stop(); } catch (Exception ignored) {}
            codec.release();
            ex.release();
        }
        listener.onProgress(100);
        return written * 1000 / Transcriber.RATE;
    }

    private static float[] toMono(ByteBuffer b, int encoding, int channels) {
        channels = Math.max(1, channels);
        if (encoding == AudioFormat.ENCODING_PCM_FLOAT) {
            int frames = b.remaining() / 4 / channels;
            float[] m = new float[frames];
            for (int i = 0; i < frames; i++) {
                float s = 0;
                for (int c = 0; c < channels; c++) s += b.getFloat();
                m[i] = s / channels;
            }
            return m;
        }
        int frames = b.remaining() / 2 / channels;
        float[] m = new float[frames];
        for (int i = 0; i < frames; i++) {
            float s = 0;
            for (int c = 0; c < channels; c++) s += b.getShort() / 32768f;
            m[i] = s / channels;
        }
        return m;
    }

    /** Streaming resampler: box-filter average when going down (anti-alias), linear when going up. */
    static class Resampler {
        final double step;            // input samples per output sample
        double pos = 0;               // position of next output sample within (carry + block)
        float[] carry = new float[0]; // unconsumed input from the previous block

        Resampler(int inRate, int outRate) {
            step = (double) inRate / outRate;
        }

        /** Returns number of output samples written. */
        int process(float[] in, BufferedOutputStream out) throws Exception {
            float[] buf = new float[carry.length + in.length];
            System.arraycopy(carry, 0, buf, 0, carry.length);
            System.arraycopy(in, 0, buf, carry.length, in.length);
            byte[] tmp = new byte[2 * ((int) (buf.length / step) + 4)];
            int n = 0;
            while (pos + Math.max(step, 1) <= buf.length && 2 * n + 1 < tmp.length) {
                float v;
                if (step > 1) {
                    int a = (int) pos, b = Math.min(buf.length, (int) (pos + step));
                    float sum = 0;
                    for (int i = a; i < b; i++) sum += buf[i];
                    v = sum / Math.max(1, b - a);
                } else {
                    int i = (int) pos;
                    double f = pos - i;
                    float x0 = buf[i];
                    float x1 = i + 1 < buf.length ? buf[i + 1] : x0;
                    v = (float) (x0 + (x1 - x0) * f);
                }
                int s16 = Math.max(-32768, Math.min(32767, Math.round(v * 32767f)));
                tmp[2 * n] = (byte) s16;
                tmp[2 * n + 1] = (byte) (s16 >> 8);
                n++;
                pos += step;
            }
            out.write(tmp, 0, 2 * n);
            int consumed = (int) Math.min(buf.length, Math.floor(pos));
            carry = java.util.Arrays.copyOfRange(buf, consumed, buf.length);
            pos -= consumed;
            return n;
        }
    }
}
