package com.alonmeller.petakol;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** Shows one note: editable title, category and text, plus the original transcript. */
public class NoteActivity extends Activity {

    public static final String EXTRA_ID = "id";

    private NoteStore.Note note;
    private EditText titleEdit, categoryEdit, bodyEdit;
    private TextView transcriptView;
    private boolean deleted = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.styleWindow(this);
        note = NoteStore.get(this, getIntent().getStringExtra(EXTRA_ID));
        if (note == null) {
            finish();
            return;
        }
        buildUi();
    }

    private EditText field(float sp, boolean bold, boolean multi) {
        EditText e = new EditText(this);
        e.setTextSize(sp);
        e.setTextColor(Ui.INK);
        e.setHintTextColor(Ui.MUTED);
        if (bold) e.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        e.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        e.setBackground(null);
        e.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
        if (multi) {
            e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
            e.setGravity(Gravity.TOP | Gravity.START);
            e.setLineSpacing(0, 1.25f);
        } else {
            e.setSingleLine(true);
        }
        return e;
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        scroll.setFillViewport(true);

        LinearLayout root = Ui.column(this);
        int pad = Ui.dp(this, 18);
        root.setPadding(pad, Ui.dp(this, 16), pad, Ui.dp(this, 30));
        scroll.addView(root);

        LinearLayout bar = Ui.row(this);
        Button back = Ui.button(this, "→ חזרה", Ui.BG, Ui.INK);
        back.setTextSize(15);
        back.setOnClickListener(v -> finish());
        bar.addView(back, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 42)));
        View spacer = new View(this);
        bar.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1));
        Button share = Ui.button(this, "שיתוף", Ui.CARD, Ui.INK);
        share.setTextSize(14);
        share.setBackground(Ui.outlined(this, Ui.CARD, Ui.LINE, 12));
        share.setOnClickListener(v -> share());
        bar.addView(share, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 42)));
        root.addView(bar);

        LinearLayout card = Ui.column(this);
        card.setBackground(Ui.outlined(this, Ui.CARD, Ui.LINE, 18));
        int cp = Ui.dp(this, 16);
        card.setPadding(cp, cp, cp, cp);

        categoryEdit = field(13, true, false);
        categoryEdit.setTextColor(Ui.ACCENT_DARK);
        categoryEdit.setHint("קטגוריה");
        categoryEdit.setText(note.category);
        card.addView(categoryEdit);

        titleEdit = field(24, true, false);
        titleEdit.setHint("נושא");
        titleEdit.setText(note.title);
        card.addView(titleEdit);

        TextView date = Ui.text(this, Ui.date(this, note.created), 12, Ui.MUTED, false);
        card.addView(date);

        View line = new View(this);
        line.setBackgroundColor(Ui.LINE);
        card.addView(line, Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 1), 12));

        bodyEdit = field(17, false, true);
        bodyEdit.setHint("תוכן הפתק");
        bodyEdit.setText(note.body);
        bodyEdit.setMinLines(4);
        card.addView(bodyEdit, Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 8));

        root.addView(card, Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 10));

        Button toggle = Ui.button(this, "הצג תמלול מלא ▾", Ui.BG, Ui.MUTED);
        toggle.setTextSize(14);
        root.addView(toggle, Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 12));

        transcriptView = Ui.text(this, note.transcript, 15, Ui.INK, false);
        transcriptView.setTextIsSelectable(true);
        transcriptView.setLineSpacing(0, 1.2f);
        transcriptView.setBackground(Ui.rounded(this, 0x14000000, 14));
        transcriptView.setPadding(cp, cp, cp, cp);
        transcriptView.setVisibility(View.GONE);
        root.addView(transcriptView, Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 4));
        toggle.setOnClickListener(v -> {
            boolean show = transcriptView.getVisibility() != View.VISIBLE;
            transcriptView.setVisibility(show ? View.VISIBLE : View.GONE);
            toggle.setText(show ? "הסתר תמלול ▴" : "הצג תמלול מלא ▾");
        });

        LinearLayout actions = Ui.row(this);
        Button resum = Ui.button(this, "✍️ סכם מחדש", Ui.ACCENT, 0xFFFFFFFF);
        resum.setOnClickListener(v -> resummarize(resum));
        actions.addView(resum, new LinearLayout.LayoutParams(0, Ui.dp(this, 50), 1));
        View gap = new View(this);
        actions.addView(gap, Ui.lp(Ui.dp(this, 10), 1));
        Button del = Ui.button(this, "🗑 מחיקה", Ui.CARD, Ui.RED);
        del.setBackground(Ui.outlined(this, Ui.CARD, Ui.LINE, 14));
        del.setOnClickListener(v -> confirmDelete());
        actions.addView(del, new LinearLayout.LayoutParams(0, Ui.dp(this, 50), 1));
        root.addView(actions, Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 20));

        setContentView(scroll);
    }

    private void readFields() {
        note.title = titleEdit.getText().toString().trim();
        note.category = categoryEdit.getText().toString().trim();
        note.body = bodyEdit.getText().toString().trim();
        if (note.title.isEmpty()) note.title = "פתק";
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (note != null && !deleted && titleEdit != null) {
            readFields();
            NoteStore.save(this, note);
        }
    }

    private void share() {
        readFields();
        StringBuilder sb = new StringBuilder(note.title).append("\n\n").append(note.body);
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_SUBJECT, note.title);
        i.putExtra(Intent.EXTRA_TEXT, sb.toString());
        startActivity(Intent.createChooser(i, "שיתוף הפתק"));
    }

    private void confirmDelete() {
        new AlertDialog.Builder(this)
                .setTitle("למחוק את הפתק?")
                .setPositiveButton("מחק", (d, w) -> {
                    deleted = true;
                    NoteStore.delete(this, note.id);
                    finish();
                })
                .setNegativeButton("ביטול", null)
                .show();
    }

    private void resummarize(Button btn) {
        if (!Summarizer.hasKey(this)) {
            new AlertDialog.Builder(this)
                    .setTitle("צריך מפתח Claude")
                    .setMessage("כדי לסכם את ההודעה לפתק, הוסיפו מפתח API של Claude במסך ההגדרות.")
                    .setPositiveButton("להגדרות", (d, w) -> startActivity(new Intent(this, SettingsActivity.class)))
                    .setNegativeButton("ביטול", null)
                    .show();
            return;
        }
        btn.setEnabled(false);
        btn.setText("מסכם…");
        Context app = getApplicationContext();
        NoteStore.Note copy = new NoteStore.Note();
        copy.transcript = note.transcript;
        new Thread(() -> {
            String err = null;
            try {
                Summarizer.summarize(app, copy);
            } catch (Exception e) {
                err = e.getMessage();
            }
            final String error = err;
            runOnUiThread(() -> {
                btn.setEnabled(true);
                btn.setText("✍️ סכם מחדש");
                if (error != null) {
                    Toast.makeText(this, error, Toast.LENGTH_LONG).show();
                    return;
                }
                titleEdit.setText(copy.title);
                categoryEdit.setText(copy.category);
                bodyEdit.setText(copy.body);
                readFields();
                NoteStore.save(this, note);
            });
        }).start();
    }
}
