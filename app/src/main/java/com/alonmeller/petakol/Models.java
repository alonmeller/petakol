package com.alonmeller.petakol;

import android.app.DownloadManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * The two AI models the app runs on the phone. They are downloaded once (the only time the
 * app uses the internet); after that, recording, transcription and summary work offline.
 */
public class Models {

    public static final String PREFS = "settings";

    public static class Spec {
        public final String key;          // "whisper" | "llm"
        public final String label;
        public final String repo;         // Hugging Face repo, first choice
        public final String[] prefer;     // substrings to prefer in the file name, in order
        public final String ext;
        public final String fallbackRepo;
        public final String fallbackFile;
        public final String localName;

        Spec(String key, String label, String repo, String[] prefer, String ext,
             String fallbackRepo, String fallbackFile, String localName) {
            this.key = key;
            this.label = label;
            this.repo = repo;
            this.prefer = prefer;
            this.ext = ext;
            this.fallbackRepo = fallbackRepo;
            this.fallbackFile = fallbackFile;
            this.localName = localName;
        }
    }

    /** Hebrew-tuned Whisper large-v3-turbo by ivrit.ai, converted for whisper.cpp. */
    public static final Spec WHISPER = new Spec(
            "whisper", "תמלול — Whisper עברית (ivrit.ai)",
            "ivrit-ai/whisper-large-v3-turbo-ggml",
            new String[]{"q8_0", "q5_1", "q5_0", "ggml-model.bin", "ggml"}, ".bin",
            "ggerganov/whisper.cpp", "ggml-large-v3-turbo-q8_0.bin",
            "whisper-he.bin");

    /** Google Gemma 3 4B instruct, 4-bit — multilingual, writes Hebrew. */
    public static final Spec LLM = new Spec(
            "llm", "סיכום — Gemma 3 4B",
            "unsloth/gemma-3-4b-it-GGUF",
            new String[]{"Q4_K_M"}, ".gguf",
            "bartowski/google_gemma-3-4b-it-GGUF", "google_gemma-3-4b-it-Q4_K_M.gguf",
            "gemma-3-4b-q4.gguf");

    public static final Spec[] ALL = {WHISPER, LLM};

    public static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static File dir(Context c) {
        File d = c.getExternalFilesDir("models");
        if (d == null) d = new File(c.getFilesDir(), "models");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    public static File file(Context c, Spec s) {
        return new File(dir(c), s.localName);
    }

    private static File partFile(Context c, Spec s) {
        return new File(dir(c), s.localName + ".part");
    }

    public static boolean ready(Context c, Spec s) {
        File f = file(c, s);
        return f.exists() && f.length() > 50L * 1024 * 1024;
    }

    public static boolean allReady(Context c) {
        for (Spec s : ALL) if (!ready(c, s)) return false;
        return true;
    }

    // ---------------------------------------------------------------- download

    /** Looks up the exact file name in the Hugging Face repo, so the newest file is used. */
    static String[] resolve(Spec s) {
        try {
            String json = get("https://huggingface.co/api/models/" + s.repo);
            JSONArray sib = new JSONObject(json).getJSONArray("siblings");
            for (String want : s.prefer) {
                for (int i = 0; i < sib.length(); i++) {
                    String name = sib.getJSONObject(i).optString("rfilename");
                    if (name.endsWith(s.ext) && name.contains(want) && !name.contains("/")
                            && !name.contains("mmproj") && !name.contains("encoder")) {
                        return new String[]{s.repo, name};
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return new String[]{s.fallbackRepo, s.fallbackFile};
    }

    private static String get(String url) throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        con.setConnectTimeout(15000);
        con.setReadTimeout(30000);
        try (InputStream in = con.getInputStream()) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int r;
            while ((r = in.read(buf)) > 0) bos.write(buf, 0, r);
            return bos.toString("UTF-8");
        } finally {
            con.disconnect();
        }
    }

    /** Starts the download in Android's download manager (survives screen-off and app exit). */
    public static void startDownload(Context c, Spec s) {
        String[] rf = resolve(s);
        String url = "https://huggingface.co/" + rf[0] + "/resolve/main/" + rf[1] + "?download=true";
        //noinspection ResultOfMethodCallIgnored
        partFile(c, s).delete();
        DownloadManager dm = (DownloadManager) c.getSystemService(Context.DOWNLOAD_SERVICE);
        DownloadManager.Request r = new DownloadManager.Request(Uri.parse(url));
        r.setTitle("פתקול — " + s.label);
        r.setDescription("הורדה חד-פעמית של מודל שרץ על הטלפון");
        r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE);
        r.setAllowedOverMetered(true);
        r.setDestinationUri(Uri.fromFile(partFile(c, s)));
        long id = dm.enqueue(r);
        prefs(c).edit().putLong("dl_" + s.key, id).putString("src_" + s.key, rf[0] + "/" + rf[1]).apply();
    }

    public static String source(Context c, Spec s) {
        return prefs(c).getString("src_" + s.key, s.repo);
    }

    public static class Status {
        public boolean ready, downloading, failed;
        public long done, total;
    }

    /** Current state; also finalizes a finished download by renaming the .part file. */
    public static Status status(Context c, Spec s) {
        Status st = new Status();
        if (ready(c, s)) {
            st.ready = true;
            st.total = st.done = file(c, s).length();
            return st;
        }
        long id = prefs(c).getLong("dl_" + s.key, -1);
        if (id < 0) return st;
        DownloadManager dm = (DownloadManager) c.getSystemService(Context.DOWNLOAD_SERVICE);
        try (Cursor cur = dm.query(new DownloadManager.Query().setFilterById(id))) {
            if (cur == null || !cur.moveToFirst()) {
                prefs(c).edit().remove("dl_" + s.key).apply();
                return st;
            }
            int status = cur.getInt(cur.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
            st.done = cur.getLong(cur.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR));
            st.total = cur.getLong(cur.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES));
            if (status == DownloadManager.STATUS_SUCCESSFUL) {
                File part = partFile(c, s);
                if (part.exists() && part.renameTo(file(c, s))) {
                    prefs(c).edit().remove("dl_" + s.key).apply();
                    st.ready = true;
                } else {
                    st.failed = true;
                }
            } else if (status == DownloadManager.STATUS_FAILED) {
                st.failed = true;
                prefs(c).edit().remove("dl_" + s.key).apply();
            } else {
                st.downloading = true;
            }
        } catch (Exception e) {
            st.failed = true;
        }
        return st;
    }

    public static void cancelOrDelete(Context c, Spec s) {
        long id = prefs(c).getLong("dl_" + s.key, -1);
        if (id >= 0) {
            DownloadManager dm = (DownloadManager) c.getSystemService(Context.DOWNLOAD_SERVICE);
            dm.remove(id);
            prefs(c).edit().remove("dl_" + s.key).apply();
        }
        //noinspection ResultOfMethodCallIgnored
        partFile(c, s).delete();
        //noinspection ResultOfMethodCallIgnored
        file(c, s).delete();
    }

    public static String mb(long bytes) {
        if (bytes <= 0) return "?";
        if (bytes >= 1024L * 1024 * 1024) return String.format("%.1f GB", bytes / (1024.0 * 1024 * 1024));
        return (bytes / (1024 * 1024)) + " MB";
    }
}
