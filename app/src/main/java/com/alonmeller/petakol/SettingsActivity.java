package com.alonmeller.petakol;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public class SettingsActivity extends Activity {

    private EditText keyEdit, modelEdit, langEdit;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.styleWindow(this);
        SharedPreferences p = Summarizer.prefs(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        LinearLayout root = Ui.column(this);
        int pad = Ui.dp(this, 18);
        root.setPadding(pad, Ui.dp(this, 16), pad, Ui.dp(this, 30));
        scroll.addView(root);

        Button back = Ui.button(this, "→ חזרה", Ui.BG, Ui.INK);
        back.setTextSize(15);
        back.setOnClickListener(v -> finish());
        LinearLayout bar = Ui.row(this);
        bar.addView(back, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 42)));
        root.addView(bar);

        root.addView(Ui.text(this, "הגדרות", 28, Ui.INK, true),
                Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 6));

        keyEdit = addField(root, "מפתח API של Claude",
                "הסיכום לפתק נעשה על ידי Claude. יוצרים מפתח ב-console.anthropic.com תחת API Keys ומדביקים כאן. בלי מפתח — ההודעה נשמרת כתמלול, והנושא הוא המילים הראשונות.",
                p.getString(Summarizer.KEY_API, ""), "sk-ant-…");
        keyEdit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);

        modelEdit = addField(root, "מודל",
                "ברירת המחדל מתאימה לרוב. אפשר להחליף ל-claude-haiku-5-5 לסיכום מהיר וזול יותר.",
                p.getString(Summarizer.KEY_MODEL, Summarizer.DEFAULT_MODEL), Summarizer.DEFAULT_MODEL);

        langEdit = addField(root, "שפת הדיבור",
                "he-IL לעברית, en-US לאנגלית, de-DE לגרמנית.",
                p.getString(Summarizer.KEY_LANG, Summarizer.DEFAULT_LANG), Summarizer.DEFAULT_LANG);

        Button save = Ui.button(this, "שמירה", Ui.ACCENT, 0xFFFFFFFF);
        save.setOnClickListener(v -> {
            p.edit()
                    .putString(Summarizer.KEY_API, keyEdit.getText().toString().trim())
                    .putString(Summarizer.KEY_MODEL, modelEdit.getText().toString().trim())
                    .putString(Summarizer.KEY_LANG, langEdit.getText().toString().trim())
                    .apply();
            Toast.makeText(this, "נשמר", Toast.LENGTH_SHORT).show();
            finish();
        });
        root.addView(save, Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 54), 26));

        setContentView(scroll);
    }

    private EditText addField(LinearLayout root, String label, String help, String value, String hint) {
        TextView l = Ui.text(this, label, 16, Ui.INK, true);
        root.addView(l, Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 22));
        TextView h = Ui.text(this, help, 13, Ui.MUTED, false);
        root.addView(h, Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 2));
        EditText e = new EditText(this);
        e.setSingleLine(true);
        e.setText(value);
        e.setHint(hint);
        e.setTextSize(15);
        e.setTextColor(Ui.INK);
        e.setHintTextColor(Ui.MUTED);
        e.setTextDirection(View.TEXT_DIRECTION_LTR);
        e.setBackground(Ui.outlined(this, Ui.CARD, Ui.LINE, 12));
        e.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 14), 0);
        root.addView(e, Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 48), 8));
        return e;
    }
}
