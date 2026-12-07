package com.alonmeller.petakol;

import android.content.Context;

import com.alonmeller.petakol.llm.LlamaLib;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns a transcript into a note (topic, category, summary, key points) with a language model
 * running on the phone. Long recordings are summarized piece by piece, then combined.
 */
public class NoteWriter {

    private static final int CONTEXT = 8192;
    private static final int PIECE_TOKENS = 3500;   // transcript tokens per piece
    private static final int FINAL_INPUT_TOKENS = 5000;

    public interface Listener {
        boolean onProgress(int percent);
    }

    private static final String FINAL_PROMPT =
            "לפניך תמלול (או סיכומי ביניים) של הודעה קולית שהקליט המשתמש.\n" +
            "התמלול נוצר אוטומטית ועלול להכיל שגיאות זיהוי, חזרות ומילות מילוי — הבן לפי ההקשר.\n" +
            "כתוב פתק מסודר בעברית. החזר JSON בלבד, בלי שום טקסט לפניו או אחריו, במבנה:\n" +
            "{\"title\": \"נושא קצר וברור, עד 6 מילים\", " +
            "\"category\": \"קטגוריה של מילה או שתיים, למשל: משימה, רעיון, עבודה, אישי, מוזיקה, פגישה, הרצאה\", " +
            "\"summary\": \"סיכום של 2 עד 4 משפטים\", " +
            "\"points\": [\"נקודה עיקרית או משימה\", \"...\"]}\n" +
            "אל תמציא פרטים שלא נאמרו.\n\n" +
            "התמלול:\n";

    private static final String PIECE_PROMPT =
            "לפניך קטע %d מתוך %d של תמלול אוטומטי של הקלטה קולית (עלולות להיות בו שגיאות זיהוי).\n" +
            "כתוב בעברית את הנקודות העיקריות של הקטע: רעיונות, החלטות, משימות, שמות ומספרים חשובים.\n" +
            "כל נקודה בשורה נפרדת שמתחילה ב-\"- \". בלי הקדמה ובלי סיכום כללי.\n\n" +
            "הקטע:\n";

    public static void run(Context c, NoteStore.Note note, Listener listener) throws Exception {
        String transcript = note.transcript.trim();
        if (transcript.isEmpty()) {
            note.title = "הקלטה ללא דיבור";
            note.category = "הקלטה";
            note.body = "לא זוהה דיבור בהקלטה.";
            return;
        }
        long h = LlamaLib.nativeLoad(Models.file(c, Models.LLM).getAbsolutePath(), CONTEXT, Transcriber.threads());
        if (h == 0) throw new Exception("טעינת מודל הסיכום נכשלה (ייתכן שאין מספיק זיכרון פנוי)");
        LlamaLib.nativeAbort(false);
        try {
            String material = transcript;
            int rounds = 0;
            // Condense until it fits in one final pass.
            while (LlamaLib.nativeCountTokens(h, material) > FINAL_INPUT_TOKENS && rounds < 3) {
                List<String> pieces = split(h, material, PIECE_TOKENS);
                StringBuilder notes = new StringBuilder();
                for (int i = 0; i < pieces.size(); i++) {
                    String out = LlamaLib.nativeGenerate(h,
                            String.format(PIECE_PROMPT, i + 1, pieces.size()) + pieces.get(i), 700, 0.3f);
                    if (out == null) throw new Exception("הסיכום נעצר");
                    notes.append(out.trim()).append('\n');
                    int pct = 5 + (int) (80.0 * (i + 1) / pieces.size() / (rounds + 1));
                    if (!listener.onProgress(Math.min(85, pct))) throw new InterruptedException();
                }
                material = notes.toString();
                rounds++;
            }
            listener.onProgress(88);
            String out = LlamaLib.nativeGenerate(h, FINAL_PROMPT + material, 900, 0.2f);
            if (out == null) throw new Exception("הסיכום נעצר");
            apply(note, out, transcript);
            listener.onProgress(100);
        } finally {
            LlamaLib.nativeFree(h);
        }
    }

    /** Splits text at sentence/word boundaries into pieces of at most maxTokens. */
    private static List<String> split(long h, String text, int maxTokens) {
        List<String> out = new ArrayList<>();
        String[] words = text.split("\\s+");
        StringBuilder cur = new StringBuilder();
        // ~ estimate first, then verify with the real tokenizer.
        int approxChars = maxTokens * 3;
        for (String w : words) {
            if (cur.length() + w.length() + 1 > approxChars && cur.length() > 0) {
                out.add(cur.toString());
                cur.setLength(0);
            }
            if (cur.length() > 0) cur.append(' ');
            cur.append(w);
        }
        if (cur.length() > 0) out.add(cur.toString());
        // Halve any piece the tokenizer says is still too long.
        List<String> fixed = new ArrayList<>();
        for (String p : out) {
            if (LlamaLib.nativeCountTokens(h, p) <= maxTokens + 500) {
                fixed.add(p);
            } else {
                int mid = p.lastIndexOf(' ', p.length() / 2);
                if (mid <= 0) mid = p.length() / 2;
                fixed.add(p.substring(0, mid));
                fixed.add(p.substring(mid).trim());
            }
        }
        return fixed;
    }

    static void apply(NoteStore.Note note, String out, String transcript) {
        try {
            int s = out.indexOf('{'), e = out.lastIndexOf('}');
            JSONObject r = new JSONObject(out.substring(s, e + 1));
            note.title = r.optString("title", "").trim();
            note.category = r.optString("category", "").trim();
            StringBuilder b = new StringBuilder(r.optString("summary", "").trim());
            JSONArray pts = r.optJSONArray("points");
            if (pts != null && pts.length() > 0) {
                if (b.length() > 0) b.append("\n\n");
                for (int i = 0; i < pts.length(); i++) {
                    String pt = pts.optString(i).trim();
                    if (!pt.isEmpty()) b.append("• ").append(pt).append('\n');
                }
            }
            note.body = b.toString().trim();
        } catch (Exception ex) {
            // The model didn't return clean JSON — keep its text as the note.
            note.body = out.replace("```json", "").replace("```", "").trim();
        }
        if (note.title.isEmpty()) note.title = firstWords(transcript, 6);
        if (note.category.isEmpty()) note.category = "הודעה";
        if (note.body.isEmpty()) note.body = transcript;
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
}
