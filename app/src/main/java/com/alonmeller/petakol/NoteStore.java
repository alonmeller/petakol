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

/** Notes kept as one JSON file in the app's private storage. */
public class NoteStore {

    public static class Note {
        public String id;
        public long created;
        public String title = "";
        public String category = "";
        public String body = "";
        public String transcript = "";

        JSONObject toJson() throws Exception {
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("created", created);
            o.put("title", title);
            o.put("category", category);
            o.put("body", body);
            o.put("transcript", transcript);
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
            return n;
        }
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
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.renameTo(file(c));
        } catch (Exception ignored) {
        }
    }

    public static synchronized Note get(Context c, String id) {
        for (Note n : all(c)) if (n.id.equals(id)) return n;
        return null;
    }

    public static synchronized void save(Context c, Note note) {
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

    public static synchronized void delete(Context c, String id) {
        List<Note> list = all(c);
        for (int i = list.size() - 1; i >= 0; i--) if (list.get(i).id.equals(id)) list.remove(i);
        writeAll(c, list);
    }
}
