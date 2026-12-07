package com.alonmeller.petakol;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/** Notes kept as one JSON file in the app's private storage. Nothing leaves the phone. */
public class NoteStore {

    public static final String ST_RECORDING = "recording";
    public static final String ST_IMPORTING = "importing";      // uploaded file being converted
    public static final String ST_PENDING = "pending";          // waiting to be transcribed
    public static final String ST_TRANSCRIBING = "transcribing";
    public static final String ST_SUMMARIZING = "summarizing";
    public static final String ST_DONE = "done";
    public static final String ST_ERROR = "error";

    public static class Note {
        public String id;
        public long created;
        public String title = "";
        public String category = "";
        public String body = "";
        public String transcript = "";
        public String status = ST_DONE;
        public int progress = 0;            // 0..100 within the current stage
        public long durationMs = 0;
        public long transcribedSamples = 0; // resume point for transcription
        public String error = "";

        JSONObject toJson() throws Exception {
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("created", created);
            o.put("title", title);
            o.put("category", category);
            o.put("body", body);
            o.put("transcript", transcript);
            o.put("status", status);
            o.put("progress", progress);
            o.put("durationMs", durationMs);
            o.put("transcribedSamples", transcribedSamples);
            o.put("error", error);
            return o;
        }

        static Note fromJson(JSONObject o) {
            Note n = new Note();
            n.id = o.optString("id");
            n.created = o.optLong("created");
            n.title = o.optString("title");
            n.category = o.optString("category");
            n.body = o.optString("body");
            n.transcript = o.optString("transcript");
            n.status = o.optString("status", ST_DONE);
            n.progress = o.optInt("progress");
            n.durationMs = o.optLong("durationMs");
            n.transcribedSamples = o.optLong("transcribedSamples");
            n.error = o.optString("error");
            return n;
        }

        public boolean isBusy() {
            return ST_RECORDING.equals(status) || ST_IMPORTING.equals(status) || ST_PENDING.equals(status)
                    || ST_TRANSCRIBING.equals(status) || ST_SUMMARIZING.equals(status);
        }
    }

    public static File audioDir(Context c) {
        File d = new File(c.getFilesDir(), "audio");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    /** Raw 16 kHz mono 16-bit PCM — crash-safe: whatever was written is usable. */
    public static File audioFile(Context c, String id) {
        return new File(audioDir(c), id + ".pcm");
    }

    /** A copy of an uploaded file, kept until it has been converted. */
    public static File importFile(Context c, String id) {
        File d = new File(c.getFilesDir(), "import");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return new File(d, id + ".src");
    }

    private static File file(Context c) {
        return new File(c.getFilesDir(), "notes.json");
    }

    public static synchronized List<Note> all(Context c) {
        List<Note> list = new ArrayList<>();
        File f = file(c);
        if (!f.exists()) return list;
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] data = new byte[(int) f.length()];
            int read = 0;
            while (read < data.length) {
                int r = in.read(data, read, data.length - read);
                if (r < 0) break;
                read += r;
            }
            JSONArray arr = new JSONArray(new String(data, 0, read, StandardCharsets.UTF_8));
            for (int i = 0; i < arr.length(); i++) list.add(Note.fromJson(arr.getJSONObject(i)));
        } catch (Exception ignored) {
        }
        Collections.sort(list, (a, b) -> Long.compare(b.created, a.created));
        return list;
    }

    private static void writeAll(Context c, List<Note> list) {
        try {
            JSONArray arr = new JSONArray();
            for (Note n : list) arr.put(n.toJson());
            File tmp = new File(c.getFilesDir(), "notes.json.tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(arr.toString().getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.renameTo(file(c));
        } catch (Exception ignored) {
        }
    }

    public static synchronized Note get(Context c, String id) {
        if (id == null) return null;
        for (Note n : all(c)) if (n.id.equals(id)) return n;
        return null;
    }

    public static synchronized Note create(Context c) {
        Note n = new Note();
        n.id = UUID.randomUUID().toString();
        n.created = System.currentTimeMillis();
        save(c, n);
        return n;
    }

    private static final java.util.Set<String> deleted = new java.util.HashSet<>();

    public static synchronized boolean isDeleted(String id) {
        return deleted.contains(id);
    }

    public static synchronized void save(Context c, Note note) {
        if (note.id != null && deleted.contains(note.id)) return; // deleted while being processed
        if (note.id == null || note.id.isEmpty()) note.id = UUID.randomUUID().toString();
        if (note.created == 0) note.created = System.currentTimeMillis();
        List<Note> list = all(c);
        boolean replaced = false;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id.equals(note.id)) {
                list.set(i, note);
                replaced = true;
                break;
            }
        }
        if (!replaced) list.add(0, note);
        writeAll(c, list);
    }

    /** Saves only the user-editable fields, so edits never overwrite background progress. */
    public static synchronized void saveEdits(Context c, String id, String title, String category, String body) {
        Note n = get(c, id);
        if (n == null) return;
        n.title = title;
        n.category = category;
        n.body = body;
        save(c, n);
    }

    public static synchronized void delete(Context c, String id) {
        deleted.add(id);
        List<Note> list = all(c);
        for (int i = list.size() - 1; i >= 0; i--) if (list.get(i).id.equals(id)) list.remove(i);
        writeAll(c, list);
        //noinspection ResultOfMethodCallIgnored
        audioFile(c, id).delete();
        //noinspection ResultOfMethodCallIgnored
        importFile(c, id).delete();
    }
}
