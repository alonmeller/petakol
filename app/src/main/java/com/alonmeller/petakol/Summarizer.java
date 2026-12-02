package com.alonmeller.petakol;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Turns a raw transcript into a titled note, using Claude when an API key is set. */
public class Summarizer {

    public static final String PREFS = "settings";
    public static final String KEY_API = "api_key";
    public static final String KEY_MODEL = "model";
    public static final String KEY_LANG = "lang";
    public static final String DEFAULT_MODEL = "claude-sonnet-5-5";
    public static final String DEFAULT_LANG = "he-IL";

    public static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean hasKey(Context c) {
        return !prefs(c).getString(KEY_API, "").trim().isEmpty();
    }

    private static final String SYSTEM_PROMPT =
            "אתה עוזר שהופך הודעות קוליות מתומללות לפתקים מסודרים וקצרים.\n" +
            "התמלול נוצר אוטומטית ועלול להכיל שגיאות זיהוי דיבור, חזרות ומילות מילוי — תקן לפי ההקשר.\n" +
            "כתוב בשפה שבה נאמרה ההודעה.\n" +
            "החזר JSON בלבד, בלי שום טקסט לפניו או אחריו, במבנה הזה:\n" +
            "{\"title\": \"נושא קצר וברור, עד 6 מילים\",\n" +
            " \"category\": \"קטגוריה אחת של מילה או שתיים, למשל: משימה, רעיון, עבודה, אישי, מוזיקה, קניות, פגישה\",\n" +
            " \"summary\": \"סיכום של משפט עד שלושה משפטים\",\n" +
            " \"points\": [\"נקודה עיקרית או משימה\", \"...\"]}\n" +
            "אם ההודעה קצרה מאוד, points יכול להיות מערך ריק. אל תמציא פרטים שלא נאמרו.";

    /** Fills title, category and body of the note. Throws if the Claude call fails. */
    public static void summarize(Context c, NoteStore.Note note) throws Exception {
        String transcript = note.transcript.trim();
        if (!hasKey(c)) {
            offline(note);
            return;
        }
        SharedPreferences p = prefs(c);
        String key = p.getString(KEY_API, "").trim();
        String model = p.getString(KEY_MODEL, DEFAULT_MODEL).trim();
        if (model.isEmpty()) model = DEFAULT_MODEL;

        JSONObject body = new JSONObject();
        body.put("model", model);
        body.put("max_tokens", 1500);
        body.put("system", SYSTEM_PROMPT);
        JSONArray messages = new JSONArray();
        JSONObject msg = new JSONObject();
        msg.put("role", "user");
        msg.put("content", "זה התמלול של ההודעה הקולית:\n\n" + transcript);
        messages.put(msg);
        body.put("messages", messages);

        HttpURLConnection con = (HttpURLConnection) new URL("https://api.anthropic.com/v1/messages").openConnection();
        con.setRequestMethod("POST");
        con.setConnectTimeout(20000);
        con.setReadTimeout(90000);
        con.setDoOutput(true);
        con.setRequestProperty("content-type", "application/json");
        con.setRequestProperty("x-api-key", key);
        con.setRequestProperty("anthropic-version", "2023-06-01");
        try (OutputStream out = con.getOutputStream()) {
            out.write(body.toString().getBytes(StandardCharsets.UTF_8));
        }
        int code = con.getResponseCode();
        InputStream in = code >= 200 && code < 300 ? con.getInputStream() : con.getErrorStream();
        String resp = readAll(in);
        con.disconnect();
        if (code < 200 || code >= 300) {
            String err = resp;
            try {
                err = new JSONObject(resp).getJSONObject("error").optString("message", resp);
            } catch (Exception ignored) {
            }
            throw new Exception("שגיאה מ-Claude (" + code + "): " + err);
        }

        JSONArray content = new JSONObject(resp).getJSONArray("content");
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < content.length(); i++) {
            JSONObject block = content.getJSONObject(i);
            if ("text".equals(block.optString("type"))) text.append(block.optString("text"));
        }
        String t = text.toString();
        int s = t.indexOf('{'), e = t.lastIndexOf('}');
        if (s < 0 || e <= s) throw new Exception("לא התקבל סיכום תקין");
        JSONObject r = new JSONObject(t.substring(s, e + 1));

        note.title = r.optString("title", "").trim();
        if (note.title.isEmpty()) note.title = firstWords(transcript, 6);
        note.category = r.optString("category", "").trim();
        StringBuilder b = new StringBuilder(r.optString("summary", "").trim());
        JSONArray pts = r.optJSONArray("points");
        if (pts != null && pts.length() > 0) {
            if (b.length() > 0) b.append("\n\n");
            for (int i = 0; i < pts.length(); i++) {
                String pt = pts.optString(i).trim();
                if (pt.isEmpty()) continue;
                b.append("• ").append(pt).append('\n');
            }
        }
        note.body = b.toString().trim();
    }

    /** Without an API key: first words as the title, the transcript as the body. */
    public static void offline(NoteStore.Note note) {
        String t = note.transcript.trim();
        note.title = firstWords(t, 6);
        if (note.category == null || note.category.isEmpty()) note.category = "הודעה";
        note.body = t;
    }

    static String firstWords(String text, int n) {
        String[] words = text.trim().split("\\s+");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < words.length && i < n; i++) {
            if (i > 0) sb.append(' ');
            sb.append(words[i]);
        }
        if (words.length > n) sb.append("…");
        return sb.length() == 0 ? "פתק" : sb.toString();
    }

    private static String readAll(InputStream in) throws Exception {
        if (in == null) return "";
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int r;
        while ((r = in.read(buf)) > 0) bos.write(buf, 0, r);
        in.close();
        return bos.toString("UTF-8");
    }
}
