package com.alonmeller.petakol;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.RandomAccessFile;

/** One note: editable topic, category and text; the transcript; and the recording itself. */
public class NoteActivity extends Activity {

    public static final String EXTRA_ID = "id";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private String id;
    private NoteStore.Note note;
    private EditText titleEdit, categoryEdit, bodyEdit;
    private TextView statusView, transcriptView;
    private LinearLayout card, actions;
    private boolean deleted = false;
    private String shownStatus = "";

    // playback
    private Button playButton;
    private SeekBar seek;
    private TextView timeView;
    private volatile boolean playing = false;
    private volatile long playPos = 0; // in samples
    private Thread playThread;

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            NoteStore.Note fresh = NoteStore.get(NoteActivity.this, id);
            if (fresh == null) { finish(); return; }
            boolean wasBusy = note.isBusy();
            note = fresh;
            if (note.isBusy()) {
                statusView.setText(MainActivity.statusText(note));
            } else if (wasBusy) {
                fillFields();
            }
            updatePlayUi();
            handler.postDelayed(this, 800);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.styleWindow(this);
        id = getIntent().getStringExtra(EXTRA_ID);
        note = NoteStore.get(this, id);
        if (note == null) {
            finish();
            return;
        }
        buildUi();
        fillFields();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (note != null) handler.post(poll);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(poll);
        if (note != null && !deleted && !note.isBusy() && titleEdit != null) saveEdits();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        playing = false;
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
        bar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        Button share = Ui.button(this, "שיתוף", Ui.CARD, Ui.INK);
        share.setTextSize(14);
        share.setBackground(Ui.outlined(this, Ui.CARD, Ui.LINE, 12));
        share.setOnClickListener(v -> share());
        bar.addView(share, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 42)));
        root.addView(bar);

        statusView = Ui.text(this, "", 16, Ui.ACCENT_DARK, true);
        statusView.setGravity(Gravity.CENTER);
        statusView.setBackground(Ui.rounded(this, 0x22E4572E, 14));
        statusView.setPadding(Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14));
        root.addView(statusView, Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 10));

        card = Ui.column(this);
        card.setBackground(Ui.outlined(this, Ui.CARD, Ui.LINE, 18));
        int cp = Ui.dp(this, 16);
        card.setPadding(cp, cp, cp, cp);

        categoryEdit = field(13, true, false);
        categoryEdit.setTextColor(Ui.ACCENT_DARK);
        categoryEdit.setHint("קטגוריה");
        card.addView(categoryEdit);

        titleEdit = field(24, true, false);
        titleEdit.setHint("נושא");
        card.addView(titleEdit);

        String meta = Ui.date(this, note.created);
        if (note.durationMs > 0) meta += "  ·  " + Ui.duration(note.durationMs);
        card.addView(Ui.text(this, meta, 12, Ui.MUTED, false));

        View line = new View(this);
        line.setBackgroundColor(Ui.LINE);
        card.addView(line, Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 1), 12));

        bodyEdit = field(17, false, true);
        bodyEdit.setHint("תוכן הפתק");
        bodyEdit.setMinLines(4);
        card.addView(bodyEdit, Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 8));
        root.addView(card, Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 10));

        // Player
        LinearLayout player = Ui.row(this);
        player.setBackground(Ui.outlined(this, Ui.CARD, Ui.LINE, 14));
        player.setPadding(Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6));
        playButton = Ui.button(this, "▶", Ui.ACCENT, 0xFFFFFFFF);
        playButton.setOnClickListener(v -> togglePlay());
        player.addView(playButton, Ui.lp(Ui.dp(this, 52), Ui.dp(this, 44)));
        seek = new SeekBar(this);
        seek.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (fromUser) { playPos = (long) p * Transcriber.RATE; updatePlayUi(); }
            }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) {}
        });
        player.addView(seek, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        timeView = Ui.text(this, "", 13, Ui.MUTED, false);
        player.addView(timeView);
        root.addView(player, Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 12));
        if (!NoteStore.audioFile(this, id).exists()) player.setVisibility(View.GONE);

        Button toggle = Ui.button(this, "הצג תמלול מלא ▾", Ui.BG, Ui.MUTED);
        toggle.setTextSize(14);
        root.addView(toggle, Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 8));

        transcriptView = Ui.text(this, "", 15, Ui.INK, false);
        transcriptView.setTextIsSelectable(true);
        transcriptView.setLineSpacing(0, 1.2f);
        transcriptView.setBackground(Ui.rounded(this, 0x14000000, 14));
        transcriptView.setPadding(cp, cp, cp, cp);
        transcriptView.setVisibility(View.GONE);
        root.addView(transcriptView, Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 4));
        toggle.setOnClickListener(v -> {
            boolean show = transcriptView.getVisibility() != View.VISIBLE;
            transcriptView.setText(note.transcript.isEmpty() ? "(עדיין אין תמלול)" : note.transcript);
            transcriptView.setVisibility(show ? View.VISIBLE : View.GONE);
            toggle.setText(show ? "הסתר תמלול ▴" : "הצג תמלול מלא ▾");
        });

        actions = Ui.column(this);
        LinearLayout r1 = Ui.row(this);
        Button rewrite = Ui.button(this, "🧠 כתוב פתק מחדש", Ui.ACCENT, 0xFFFFFFFF);
        rewrite.setTextSize(15);
        rewrite.setOnClickListener(v -> reprocess(false));
        r1.addView(rewrite, new LinearLayout.LayoutParams(0, Ui.dp(this, 50), 1));
        r1.addView(new View(this), Ui.lp(Ui.dp(this, 10), 1));
        Button retrans = Ui.button(this, "✍️ תמלל מחדש", Ui.CARD, Ui.INK);
        retrans.setTextSize(15);
        retrans.setBackground(Ui.outlined(this, Ui.CARD, Ui.LINE, 14));
        retrans.setOnClickListener(v -> reprocess(true));
        r1.addView(retrans, new LinearLayout.LayoutParams(0, Ui.dp(this, 50), 1));
        actions.addView(r1);
        Button del = Ui.button(this, "🗑 מחיקת הפתק וההקלטה", Ui.CARD, Ui.RED);
        del.setTextSize(15);
        del.setBackground(Ui.outlined(this, Ui.CARD, Ui.LINE, 14));
        del.setOnClickListener(v -> confirmDelete());
        actions.addView(del, Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 50), 10));
        root.addView(actions, Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 20));

        setContentView(scroll);
    }

    private void fillFields() {
        boolean busy = note.isBusy();
        statusView.setVisibility(busy || NoteStore.ST_ERROR.equals(note.status) ? View.VISIBLE : View.GONE);
        if (busy) statusView.setText(MainActivity.statusText(note));
        else if (NoteStore.ST_ERROR.equals(note.status))
            statusView.setText("⚠️ העיבוד נכשל: " + note.error + "\nאפשר לנסות שוב עם \"תמלל מחדש\".");
        card.setVisibility(busy ? View.GONE : View.VISIBLE);
        titleEdit.setText(note.title);
        categoryEdit.setText(note.category);
        bodyEdit.setText(note.body);
        if (transcriptView.getVisibility() == View.VISIBLE) transcriptView.setText(note.transcript);
        for (int i = 0; i < actions.getChildCount(); i++) actions.getChildAt(i).setEnabled(!busy);
        actions.setAlpha(busy ? 0.4f : 1f);
    }

    private void saveEdits() {
        String t = titleEdit.getText().toString().trim();
        NoteStore.saveEdits(this, id, t.isEmpty() ? "פתק" : t,
                categoryEdit.getText().toString().trim(), bodyEdit.getText().toString().trim());
    }

    private void share() {
        String text = titleEdit.getText() + "\n\n" + bodyEdit.getText();
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_SUBJECT, titleEdit.getText().toString());
        i.putExtra(Intent.EXTRA_TEXT, text);
        startActivity(Intent.createChooser(i, "שיתוף הפתק"));
    }

    private void confirmDelete() {
        new AlertDialog.Builder(this)
                .setTitle("למחוק את הפתק ואת ההקלטה?")
                .setPositiveButton("מחק", (d, w) -> {
                    deleted = true;
                    playing = false;
                    NoteStore.delete(this, id);
                    finish();
                })
                .setNegativeButton("ביטול", null)
                .show();
    }

    private void reprocess(boolean retranscribe) {
        if (!Models.allReady(this)) {
            Toast.makeText(this, "צריך קודם להוריד את המודלים במסך ההגדרות", Toast.LENGTH_LONG).show();
            startActivity(new Intent(this, SettingsActivity.class));
            return;
        }
        if (retranscribe && !NoteStore.audioFile(this, id).exists()) {
            Toast.makeText(this, "ההקלטה כבר לא שמורה, אפשר רק לכתוב את הפתק מחדש", Toast.LENGTH_LONG).show();
            return;
        }
        saveEdits();
        note = NoteStore.get(this, id);
        if (note == null) return;
        if (retranscribe || note.transcript.isEmpty()) {
            note.transcript = "";
            note.transcribedSamples = 0;
            note.status = NoteStore.ST_PENDING;
        } else {
            note.status = NoteStore.ST_SUMMARIZING;
        }
        note.progress = 0;
        note.error = "";
        NoteStore.save(this, note);
        WorkService.start(this, WorkService.ACTION_PROCESS);
        fillFields();
    }

    // ---------------------------------------------------------------- playback

    private long totalSamples() {
        return NoteStore.audioFile(this, id).length() / 2;
    }

    private void updatePlayUi() {
        long total = totalSamples();
        seek.setMax((int) (total / Transcriber.RATE));
        seek.setProgress((int) (playPos / Transcriber.RATE));
        timeView.setText(Ui.duration(playPos * 1000 / Transcriber.RATE) + " / " + Ui.duration(total * 1000 / Transcriber.RATE));
        playButton.setText(playing ? "❚❚" : "▶");
    }

    private void togglePlay() {
        if (playing) {
            playing = false;
            updatePlayUi();
            return;
        }
        File f = NoteStore.audioFile(this, id);
        if (!f.exists()) return;
        if (playPos >= totalSamples()) playPos = 0;
        playing = true;
        updatePlayUi();
        playThread = new Thread(() -> {
            int rate = Transcriber.RATE;
            int min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
            AudioTrack track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setSampleRate(rate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(Math.max(min, rate))
                    .build();
            try (RandomAccessFile raf = new RandomAccessFile(f, "r")) {
                track.play();
                byte[] buf = new byte[rate / 5 * 2];
                while (playing) {
                    long pos = playPos;
                    raf.seek(pos * 2);
                    int r = raf.read(buf);
                    if (r <= 0) break;
                    track.write(buf, 0, r);
                    if (playPos == pos) playPos = pos + r / 2; // unless the user moved the slider
                }
            } catch (Exception ignored) {
            } finally {
                try { track.stop(); } catch (Exception ignored) {}
                track.release();
                playing = false;
                handler.post(this::updatePlayUi);
            }
        });
        playThread.start();
    }
}
