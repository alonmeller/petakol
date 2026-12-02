package com.alonmeller.petakol;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {

    private static final int REQ_MIC = 1;

    private final Handler handler = new Handler(Looper.getMainLooper());

    private SpeechRecognizer recognizer;
    private Intent recognizerIntent;

    /** idle → recording → finishing → (summarizing) → idle */
    private enum State { IDLE, RECORDING, FINISHING, SUMMARIZING }
    private State state = State.IDLE;

    private final StringBuilder finalText = new StringBuilder();
    private String partialText = "";
    private int errorStreak = 0;
    private long recordStart;
    private boolean mutedBeeps = false;

    private Button recordButton;
    private TextView statusView;
    private TextView liveView;
    private ScrollView liveScroll;
    private TextView emptyView;
    private EditText searchBox;
    private NotesAdapter adapter;

    private final Runnable timerTick = new Runnable() {
        @Override public void run() {
            if (state != State.RECORDING) return;
            long s = (System.currentTimeMillis() - recordStart) / 1000;
            statusView.setText(String.format("מקליט…  %d:%02d", s / 60, s % 60));
            handler.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.styleWindow(this);
        buildUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshList();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (state == State.RECORDING) stopRecording();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacksAndMessages(null);
        restoreBeeps();
        if (recognizer != null) recognizer.destroy();
    }

    // ---------------------------------------------------------------- UI

    private void buildUi() {
        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Ui.BG);
        int pad = Ui.dp(this, 18);
        root.setPadding(pad, Ui.dp(this, 22), pad, 0);

        LinearLayout header = Ui.row(this);
        TextView title = Ui.text(this, "פתקול", 30, Ui.INK, true);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button settings = Ui.button(this, "הגדרות", Ui.CARD, Ui.INK);
        settings.setTextSize(14);
        settings.setBackground(Ui.outlined(this, Ui.CARD, Ui.LINE, 12));
        settings.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        header.addView(settings, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 42)));
        root.addView(header);

        TextView sub = Ui.text(this, "מקליטים — והופך לפתק מסודר עם נושא", 14, Ui.MUTED, false);
        root.addView(sub, Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 2));

        recordButton = Ui.button(this, "🎙  הקלט הודעה", Ui.ACCENT, 0xFFFFFFFF);
        recordButton.setTextSize(20);
        recordButton.setBackground(Ui.rounded(this, Ui.ACCENT, 22));
        recordButton.setOnClickListener(v -> onRecordClicked());
        root.addView(recordButton, Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 76), 18));

        statusView = Ui.text(this, "", 14, Ui.MUTED, false);
        statusView.setGravity(Gravity.CENTER);
        statusView.setVisibility(View.GONE);
        root.addView(statusView, Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 8));

        liveScroll = new ScrollView(this);
        liveScroll.setBackground(Ui.outlined(this, Ui.CARD, Ui.LINE, 14));
        liveView = Ui.text(this, "", 17, Ui.INK, false);
        liveView.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
        liveView.setLineSpacing(0, 1.2f);
        liveScroll.addView(liveView);
        liveScroll.setVisibility(View.GONE);
        root.addView(liveScroll, Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 150), 8));

        searchBox = new EditText(this);
        searchBox.setHint("חיפוש בפתקים");
        searchBox.setSingleLine(true);
        searchBox.setTextSize(15);
        searchBox.setTextColor(Ui.INK);
        searchBox.setHintTextColor(Ui.MUTED);
        searchBox.setTextDirection(View.TEXT_DIRECTION_RTL);
        searchBox.setBackground(Ui.outlined(this, Ui.CARD, Ui.LINE, 12));
        searchBox.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 14), 0);
        searchBox.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable s) { refreshList(); }
        });
        root.addView(searchBox, Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 46), 18));

        emptyView = Ui.text(this, "עוד אין פתקים.\nלחצו על \"הקלט הודעה\" ודברו חופשי.", 15, Ui.MUTED, false);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setPadding(0, Ui.dp(this, 40), 0, 0);
        root.addView(emptyView, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        ListView list = new ListView(this);
        list.setDivider(null);
        list.setDividerHeight(0);
        list.setClipToPadding(false);
        list.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 24));
        adapter = new NotesAdapter(this);
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, pos, id) -> openNote(adapter.items.get(pos).id));
        list.setOnItemLongClickListener((p, v, pos, id) -> {
            NoteStore.Note n = adapter.items.get(pos);
            new AlertDialog.Builder(this)
                    .setTitle("למחוק את הפתק?")
                    .setMessage(n.title)
                    .setPositiveButton("מחק", (d, w) -> { NoteStore.delete(this, n.id); refreshList(); })
                    .setNegativeButton("ביטול", null)
                    .show();
            return true;
        });
        root.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        setContentView(root);
    }

    private void refreshList() {
        if (adapter == null) return;
        String q = searchBox.getText().toString().trim();
        List<NoteStore.Note> all = NoteStore.all(this);
        List<NoteStore.Note> shown = new ArrayList<>();
        for (NoteStore.Note n : all) {
            if (q.isEmpty() || n.title.contains(q) || n.body.contains(q)
                    || n.category.contains(q) || n.transcript.contains(q)) shown.add(n);
        }
        adapter.items = shown;
        adapter.notifyDataSetChanged();
        emptyView.setVisibility(all.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void openNote(String id) {
        Intent i = new Intent(this, NoteActivity.class);
        i.putExtra(NoteActivity.EXTRA_ID, id);
        startActivity(i);
    }

    private void setUiState(State s) {
        state = s;
        switch (s) {
            case IDLE:
                recordButton.setEnabled(true);
                recordButton.setText("🎙  הקלט הודעה");
                recordButton.setBackground(Ui.rounded(this, Ui.ACCENT, 22));
                statusView.setVisibility(View.GONE);
                liveScroll.setVisibility(View.GONE);
                break;
            case RECORDING:
                recordButton.setEnabled(true);
                recordButton.setText("⏹  סיום ויצירת פתק");
                recordButton.setBackground(Ui.rounded(this, Ui.RED, 22));
                statusView.setVisibility(View.VISIBLE);
                liveScroll.setVisibility(View.VISIBLE);
                break;
            case FINISHING:
                recordButton.setEnabled(false);
                recordButton.setText("רגע…");
                recordButton.setBackground(Ui.rounded(this, Ui.ACCENT_DARK, 22));
                statusView.setText("מסיים להקשיב…");
                break;
            case SUMMARIZING:
                recordButton.setEnabled(false);
                recordButton.setText("✍️  מסכם לפתק…");
                recordButton.setBackground(Ui.rounded(this, Ui.ACCENT_DARK, 22));
                statusView.setVisibility(View.VISIBLE);
                statusView.setText(Summarizer.hasKey(this) ? "Claude כותב את הפתק" : "שומר את הפתק");
                break;
        }
    }

    // ---------------------------------------------------------------- Recording

    private void onRecordClicked() {
        if (state == State.IDLE) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
                return;
            }
            startRecording();
        } else if (state == State.RECORDING) {
            stopRecording();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        if (requestCode == REQ_MIC) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startRecording();
            } else {
                Toast.makeText(this, "בלי גישה למיקרופון אי אפשר להקליט", Toast.LENGTH_LONG).show();
            }
        }
    }

    private void startRecording() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            new AlertDialog.Builder(this)
                    .setTitle("זיהוי דיבור לא זמין")
                    .setMessage("בטלפון לא נמצא שירות זיהוי דיבור. התקינו או עדכנו את אפליקציית Google (או \"Speech Recognition & Synthesis\") מחנות Play ונסו שוב.")
                    .setPositiveButton("אישור", null)
                    .show();
            return;
        }
        if (recognizer == null) {
            recognizer = SpeechRecognizer.createSpeechRecognizer(this);
            recognizer.setRecognitionListener(listener);
        }
        String lang = Summarizer.prefs(this).getString(Summarizer.KEY_LANG, Summarizer.DEFAULT_LANG).trim();
        if (lang.isEmpty()) lang = Summarizer.DEFAULT_LANG;
        recognizerIntent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        recognizerIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        recognizerIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang);
        recognizerIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, lang);
        recognizerIntent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        recognizerIntent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        recognizerIntent.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());
        recognizerIntent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 4000L);
        recognizerIntent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 4000L);
        recognizerIntent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 15000L);

        finalText.setLength(0);
        partialText = "";
        errorStreak = 0;
        liveView.setText("");
        liveView.setHint("דברו… הטקסט יופיע כאן");
        recordStart = System.currentTimeMillis();
        muteBeeps();
        setUiState(State.RECORDING);
        handler.post(timerTick);
        listen();
    }

    private void listen() {
        if (state != State.RECORDING) return;
        try {
            recognizer.startListening(recognizerIntent);
        } catch (Exception e) {
            handler.postDelayed(this::listen, 300);
        }
    }

    private void stopRecording() {
        setUiState(State.FINISHING);
        try {
            recognizer.stopListening();
        } catch (Exception ignored) {
        }
        // If the recognizer doesn't deliver a final result quickly, use what we have.
        handler.postDelayed(finishTimeout, 2500);
    }

    private final Runnable finishTimeout = () -> {
        if (state == State.FINISHING) {
            try { recognizer.cancel(); } catch (Exception ignored) {}
            finishRecording();
        }
    };

    private void appendFinal(String s) {
        if (s == null) return;
        s = s.trim();
        if (s.isEmpty()) return;
        if (finalText.length() > 0) finalText.append(' ');
        finalText.append(s);
    }

    private void updateLive() {
        String shown = finalText.toString();
        if (!partialText.isEmpty()) shown = shown.isEmpty() ? partialText : shown + " " + partialText;
        liveView.setText(shown);
        liveScroll.post(() -> liveScroll.fullScroll(View.FOCUS_DOWN));
    }

    private void finishRecording() {
        handler.removeCallbacks(finishTimeout);
        handler.removeCallbacks(timerTick);
        restoreBeeps();
        if (!partialText.isEmpty()) {
            appendFinal(partialText);
            partialText = "";
        }
        String transcript = finalText.toString().trim();
        if (transcript.isEmpty()) {
            setUiState(State.IDLE);
            Toast.makeText(this, "לא נקלט דיבור. נסו שוב, קרוב יותר למיקרופון.", Toast.LENGTH_LONG).show();
            return;
        }
        makeNote(transcript);
    }

    private void makeNote(String transcript) {
        setUiState(State.SUMMARIZING);
        NoteStore.Note note = new NoteStore.Note();
        note.transcript = transcript;
        Context app = getApplicationContext();
        new Thread(() -> {
            String error = null;
            try {
                Summarizer.summarize(app, note);
            } catch (Exception e) {
                error = e.getMessage();
                Summarizer.offline(note);
            }
            NoteStore.save(app, note);
            final String err = error;
            runOnUiThread(() -> {
                setUiState(State.IDLE);
                refreshList();
                if (err != null) {
                    Toast.makeText(this, "הפתק נשמר בלי סיכום. " + err, Toast.LENGTH_LONG).show();
                }
                openNote(note.id);
            });
        }).start();
    }

    private final RecognitionListener listener = new RecognitionListener() {
        @Override public void onReadyForSpeech(Bundle params) {}
        @Override public void onBeginningOfSpeech() {}
        @Override public void onRmsChanged(float rmsdB) {}
        @Override public void onBufferReceived(byte[] buffer) {}
        @Override public void onEndOfSpeech() {}
        @Override public void onEvent(int eventType, Bundle params) {}

        @Override
        public void onPartialResults(Bundle b) {
            ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
            if (r != null && !r.isEmpty() && r.get(0) != null) {
                partialText = r.get(0).trim();
                updateLive();
            }
        }

        @Override
        public void onResults(Bundle b) {
            ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
            String best = (r != null && !r.isEmpty()) ? r.get(0) : null;
            if (best != null && !best.trim().isEmpty()) {
                appendFinal(best);
                partialText = "";
            } else if (!partialText.isEmpty()) {
                appendFinal(partialText);
                partialText = "";
            }
            errorStreak = 0;
            updateLive();
            if (state == State.RECORDING) {
                // Keep listening: long messages are stitched from several recognition sessions.
                handler.postDelayed(MainActivity.this::listen, 80);
            } else if (state == State.FINISHING) {
                finishRecording();
            }
        }

        @Override
        public void onError(int error) {
            if (state == State.FINISHING) {
                finishRecording();
                return;
            }
            if (state != State.RECORDING) return;
            if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                handler.removeCallbacks(timerTick);
                restoreBeeps();
                setUiState(State.IDLE);
                Toast.makeText(MainActivity.this, "אין הרשאת מיקרופון", Toast.LENGTH_LONG).show();
                return;
            }
            // Keep any words heard before the error.
            if (!partialText.isEmpty()) {
                appendFinal(partialText);
                partialText = "";
                updateLive();
            }
            boolean quiet = error == SpeechRecognizer.ERROR_NO_MATCH
                    || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT;
            if (!quiet) errorStreak++;
            if (errorStreak >= 6) {
                String msg = error == SpeechRecognizer.ERROR_NETWORK || error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT
                        ? "בעיית רשת בזיהוי הדיבור" : "זיהוי הדיבור נעצר (קוד " + error + ")";
                Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show();
                setUiState(State.FINISHING);
                finishRecording();
                return;
            }
            if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || error == SpeechRecognizer.ERROR_CLIENT) {
                try { recognizer.cancel(); } catch (Exception ignored) {}
            }
            handler.postDelayed(MainActivity.this::listen, quiet ? 80 : 400);
        }
    };

    /** Many phones beep each time listening restarts; silence that while recording. */
    private void muteBeeps() {
        try {
            AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0);
            am.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, AudioManager.ADJUST_MUTE, 0);
            am.adjustStreamVolume(AudioManager.STREAM_SYSTEM, AudioManager.ADJUST_MUTE, 0);
            mutedBeeps = true;
        } catch (Exception ignored) {
        }
    }

    private void restoreBeeps() {
        if (!mutedBeeps) return;
        mutedBeeps = false;
        handler.postDelayed(() -> {
            try {
                AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0);
                am.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, AudioManager.ADJUST_UNMUTE, 0);
                am.adjustStreamVolume(AudioManager.STREAM_SYSTEM, AudioManager.ADJUST_UNMUTE, 0);
            } catch (Exception ignored) {
            }
        }, 600);
    }

    // ---------------------------------------------------------------- List

    private static class NotesAdapter extends BaseAdapter {
        final Context c;
        List<NoteStore.Note> items = new ArrayList<>();

        NotesAdapter(Context c) { this.c = c; }

        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override
        public View getView(int pos, View convert, ViewGroup parent) {
            NoteStore.Note n = items.get(pos);
            LinearLayout wrap = new LinearLayout(c);
            wrap.setPadding(0, Ui.dp(c, 5), 0, Ui.dp(c, 5));
            LinearLayout card = Ui.column(c);
            card.setBackground(Ui.outlined(c, Ui.CARD, Ui.LINE, 16));
            int p = Ui.dp(c, 14);
            card.setPadding(p, p, p, p);

            LinearLayout top = Ui.row(c);
            TextView t = Ui.text(c, n.title, 18, Ui.INK, true);
            t.setMaxLines(2);
            top.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            if (n.category != null && !n.category.isEmpty()) {
                TextView chip = Ui.text(c, n.category, 12, Ui.ACCENT_DARK, true);
                chip.setBackground(Ui.rounded(c, 0x22E4572E, 10));
                chip.setPadding(Ui.dp(c, 9), Ui.dp(c, 3), Ui.dp(c, 9), Ui.dp(c, 3));
                LinearLayout.LayoutParams lp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.setMarginStart(Ui.dp(c, 8));
                top.addView(chip, lp);
            }
            card.addView(top);

            String preview = n.body.replace('\n', ' ');
            TextView b = Ui.text(c, preview, 14, Ui.INK, false);
            b.setMaxLines(2);
            b.setAlpha(0.8f);
            card.addView(b, Ui.lpMargin(c, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 6));

            TextView d = Ui.text(c, Ui.date(c, n.created), 12, Ui.MUTED, false);
            card.addView(d, Ui.lpMargin(c, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 8));

            wrap.addView(card, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return wrap;
        }
    }
}
