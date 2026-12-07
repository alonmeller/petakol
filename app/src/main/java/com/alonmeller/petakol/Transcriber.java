package com.alonmeller.petakol;

import android.content.Context;

import com.alonmeller.petakol.whisper.WhisperLib;

import java.io.File;
import java.io.RandomAccessFile;

/**
 * Transcribes a recording on the phone with whisper.cpp, a few minutes at a time.
 * After every piece the text and position are saved, so a long job resumes where it stopped.
 */
public class Transcriber {

    public static final int RATE = 16000;
    private static final int CHUNK_SEC = 240;      // nominal piece length
    private static final int SEARCH_SEC = 20;      // look this far back for a quiet place to cut

    public interface Listener {
        /** Return false to stop (e.g. a new recording started). */
        boolean onProgress(NoteStore.Note note);
    }

    public static int threads() {
        int cores = Runtime.getRuntime().availableProcessors();
        return Math.max(2, Math.min(6, cores - 2));
    }

    /** Returns true when the whole file is done; false if stopped early or failed. */
    public static boolean run(Context c, NoteStore.Note note, Listener listener) throws Exception {
        File audio = NoteStore.audioFile(c, note.id);
        if (!audio.exists()) throw new Exception("קובץ ההקלטה לא נמצא");
        long totalSamples = audio.length() / 2;
        if (totalSamples == 0) return true;

        String lang = Models.prefs(c).getString("lang", "he");
        long handle = WhisperLib.nativeInit(Models.file(c, Models.WHISPER).getAbsolutePath());
        if (handle == 0) throw new Exception("טעינת מודל התמלול נכשלה");
        WhisperLib.nativeAbort(false);
        try (RandomAccessFile raf = new RandomAccessFile(audio, "r")) {
            long pos = Math.min(note.transcribedSamples, totalSamples);
            while (pos < totalSamples) {
                long remaining = totalSamples - pos;
                int len = (int) Math.min(remaining, (long) (CHUNK_SEC + SEARCH_SEC) * RATE);
                short[] pcm = read(raf, pos, len);
                // Don't cut in the middle of a word: end the piece at the quietest moment
                // of its last seconds (unless this is the end of the recording).
                int cut = len;
                if (remaining > len) cut = quietestCut(pcm, CHUNK_SEC * RATE, len);

                float[] samples = new float[cut];
                double energy = 0;
                for (int i = 0; i < cut; i++) {
                    samples[i] = pcm[i] / 32768f;
                    energy += samples[i] * samples[i];
                }
                double rms = Math.sqrt(energy / Math.max(1, cut));

                String text = "";
                if (rms > 0.002) { // skip pieces that are pure silence (whisper invents words there)
                    text = WhisperLib.nativeTranscribe(handle, samples, lang, threads());
                    if (text == null) return false; // aborted
                }
                text = cleanRepeats(text.trim());
                if (!text.isEmpty()) {
                    note.transcript = note.transcript.isEmpty() ? text : note.transcript + " " + text;
                }
                pos += cut;
                note.transcribedSamples = pos;
                note.progress = (int) (100 * pos / totalSamples);
                NoteStore.save(c, note);
                if (!listener.onProgress(note)) return false;
            }
        } finally {
            WhisperLib.nativeFree(handle);
        }
        return true;
    }

    private static short[] read(RandomAccessFile raf, long samplePos, int count) throws Exception {
        byte[] b = new byte[count * 2];
        raf.seek(samplePos * 2);
        raf.readFully(b);
        short[] s = new short[count];
        for (int i = 0; i < count; i++) s[i] = (short) ((b[2 * i] & 0xff) | (b[2 * i + 1] << 8));
        return s;
    }

    /** Index (between from and to) at the centre of the quietest 0.3 s window. */
    private static int quietestCut(short[] pcm, int from, int to) {
        int win = RATE * 3 / 10;
        int start = Math.max(0, from - SEARCH_SEC * RATE);
        int end = Math.min(pcm.length, to);
        long best = Long.MAX_VALUE;
        int bestAt = Math.min(from, end);
        for (int s = start; s + win <= end; s += win / 2) {
            long e = 0;
            for (int i = s; i < s + win; i++) e += Math.abs(pcm[i]);
            if (e < best) {
                best = e;
                bestAt = s + win / 2;
            }
        }
        return Math.max(RATE, bestAt);
    }

    /** Whisper sometimes loops on one phrase over noise; collapse runs of 3+ identical sentences. */
    static String cleanRepeats(String text) {
        if (text.isEmpty()) return text;
        String[] parts = text.split("(?<=[.!?])\\s+");
        StringBuilder sb = new StringBuilder();
        String prev = null;
        int run = 0;
        for (String p : parts) {
            String key = p.trim();
            if (key.equals(prev)) {
                run++;
                if (run >= 2) continue;
            } else {
                run = 0;
            }
            prev = key;
            if (sb.length() > 0) sb.append(' ');
            sb.append(key);
        }
        return sb.toString();
    }
}
