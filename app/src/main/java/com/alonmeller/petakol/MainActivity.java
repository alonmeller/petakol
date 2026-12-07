package com.alonmeller.petakol;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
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
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.UUID;
import java.util.List;

public class MainActivity extends Activity {

    private static final int REQ_PERMS = 1;
    private static final int REQ_PICK = 2;

    private final Handler handler = new Handler(Looper.getMainLooper());

    private Button recordButton;
    private TextView statusView;
    private TextView modelsBanner;
    private TextView emptyView;
    private EditText searchBox;
    private NotesAdapter adapter;
    private boolean wasRecording = false;
    private String lastListSignature = "";

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            updateRecordUi();
            refreshList();
            handler.postDelayed(this, 700);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.styleWindow(this);
        buildUi();
        handleShare(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleShare(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        WorkService.resumeIfNeeded(this);
        modelsBanner.setVisibility(Models.allReady(this) ? View.GONE : View.VISIBLE);
        lastListSignature = "";
        handler.post(tick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(tick);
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

        TextView sub = Ui.text(this, "מקליטים — והטלפון עצמו הופך את זה לפתק. בלי ענן.", 14, Ui.MUTED, false);
        root.addView(sub, Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 2));

        modelsBanner = Ui.text(this, "⬇️  לפני התמלול הראשון צריך להוריד את המודלים (פעם אחת). לחצו כאן.", 14, Ui.ACCENT_DARK, true);
        modelsBanner.setBackground(Ui.rounded(this, 0x22E4572E, 12));
        modelsBanner.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
        modelsBanner.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        root.addView(modelsBanner, Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 12));

        recordButton = Ui.button(this, "", Ui.ACCENT, 0xFFFFFFFF);
        recordButton.setTextSize(20);
        recordButton.setOnClickListener(v -> onRecordClicked());
        root.addView(recordButton, Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 76), 16));

        Button upload = Ui.button(this, "📂  העלאת קובץ קול מהטלפון", Ui.CARD, Ui.INK);
        upload.setTextSize(16);
        upload.setBackground(Ui.outlined(this, Ui.CARD, Ui.LINE, 18));
        upload.setOnClickListener(v -> pickFiles());
        root.addView(upload, Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 54), 10));

        statusView = Ui.text(this, "", 14, Ui.MUTED, false);
        statusView.setGravity(Gravity.CENTER);
        root.addView(statusView, Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 8));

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
            public void afterTextChanged(Editable s) { lastListSignature = ""; refreshList(); }
        });
        root.addView(searchBox, Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 46), 14));

        emptyView = Ui.text(this, "עוד אין פתקים.\nלחצו על \"הקלט\" ודברו חופשי — אפשר לכבות את המסך.", 15, Ui.MUTED, false);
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
        list.setOnItemClickListener((p, v, pos, id) -> {
            NoteStore.Note n = adapter.items.get(pos);
            if (NoteStore.ST_RECORDING.equals(n.status)) return;
            Intent i = new Intent(this, NoteActivity.class);
            i.putExtra(NoteActivity.EXTRA_ID, n.id);
            startActivity(i);
        });
        list.setOnItemLongClickListener((p, v, pos, id) -> {
            NoteStore.Note n = adapter.items.get(pos);
            if (NoteStore.ST_RECORDING.equals(n.status)) return true;
            new AlertDialog.Builder(this)
                    .setTitle("למחוק את הפתק וההקלטה?")
                    .setMessage(n.title)
                    .setPositiveButton("מחק", (d, w) -> {
                        NoteStore.delete(this, n.id);
                        lastListSignature = "";
                        refreshList();
                    })
                    .setNegativeButton("ביטול", null)
                    .show();
            return true;
        });
        root.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        setContentView(root);
        updateRecordUi();
    }

    private void updateRecordUi() {
        boolean rec = WorkService.recording;
        if (rec) {
            long s = (System.currentTimeMillis() - WorkService.recordStart) / 1000;
            recordButton.setText("⏹  סיום הקלטה");
            recordButton.setBackground(Ui.rounded(this, Ui.RED, 22));
            statusView.setText(String.format("מקליט…  %d:%02d:%02d  ·  אפשר לכבות את המסך", s / 3600, (s / 60) % 60, s % 60));
        } else {
            recordButton.setText("🎙  הקלט");
            recordButton.setBackground(Ui.rounded(this, Ui.ACCENT, 22));
            String id = WorkService.processingId;
            NoteStore.Note n = id != null ? NoteStore.get(this, id) : null;
            if (n != null) statusView.setText(statusText(n));
            else statusView.setText("");
            if (wasRecording && WorkService.stopReason != null) {
                Toast.makeText(this, WorkService.stopReason, Toast.LENGTH_LONG).show();
            }
        }
        statusView.setVisibility(statusView.getText().length() == 0 ? View.GONE : View.VISIBLE);
        wasRecording = rec;
    }

    static String statusText(NoteStore.Note n) {
        switch (n.status) {
            case NoteStore.ST_RECORDING: return "🎙 מקליט…";
            case NoteStore.ST_IMPORTING: return "📥 מכין את הקובץ — " + n.progress + "%";
            case NoteStore.ST_PENDING: return "⏳ ממתין לעיבוד";
            case NoteStore.ST_TRANSCRIBING: return "✍️ מתמלל על הטלפון — " + n.progress + "%";
            case NoteStore.ST_SUMMARIZING: return "🧠 כותב את הפתק — " + n.progress + "%";
            case NoteStore.ST_ERROR: return "⚠️ העיבוד נכשל";
            default: return "";
        }
    }

    private void refreshList() {
        if (adapter == null) return;
        String q = searchBox.getText().toString().trim();
        List<NoteStore.Note> all = NoteStore.all(this);
        List<NoteStore.Note> shown = new ArrayList<>();
        StringBuilder sig = new StringBuilder(q);
        for (NoteStore.Note n : all) {
            if (q.isEmpty() || n.title.contains(q) || n.body.contains(q)
                    || n.category.contains(q) || n.transcript.contains(q)) {
                shown.add(n);
                sig.append(n.id).append(n.status).append(n.progress).append(n.title.hashCode());
            }
        }
        String s = sig.toString();
        if (!s.equals(lastListSignature)) {
            lastListSignature = s;
            adapter.items = shown;
            adapter.notifyDataSetChanged();
        }
        emptyView.setVisibility(all.isEmpty() ? View.VISIBLE : View.GONE);
    }

    // ---------------------------------------------------------------- recording

    private void onRecordClicked() {
        if (WorkService.recording) {
            WorkService.start(this, WorkService.ACTION_STOP);
            return;
        }
        List<String> need = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.RECORD_AUDIO);
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.POST_NOTIFICATIONS);
        if (!need.isEmpty()) {
            requestPermissions(need.toArray(new String[0]), REQ_PERMS);
            return;
        }
        if (askBatteryOnce()) return;
        WorkService.start(this, WorkService.ACTION_START);
        handler.postDelayed(this::updateRecordUi, 300);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        if (requestCode != REQ_PERMS) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            onRecordClicked();
        } else {
            Toast.makeText(this, "בלי גישה למיקרופון אי אפשר להקליט", Toast.LENGTH_LONG).show();
        }
    }

    /** So Samsung's battery saver doesn't stop a long recording. Asks once. */
    private boolean askBatteryOnce() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (pm.isIgnoringBatteryOptimizations(getPackageName())) return false;
        if (Models.prefs(this).getBoolean("asked_battery", false)) return false;
        Models.prefs(this).edit().putBoolean("asked_battery", true).apply();
        new AlertDialog.Builder(this)
                .setTitle("הקלטה ארוכה עם מסך כבוי")
                .setMessage("כדי שהטלפון לא יעצור הקלטה ארוכה או עיבוד ארוך, כדאי לאשר לפתקול לרוץ בלי הגבלת סוללה.")
                .setPositiveButton("אישור", (d, w) -> {
                    try {
                        Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                Uri.parse("package:" + getPackageName()));
                        startActivity(i);
                    } catch (Exception e) {
                        Toast.makeText(this, "אפשר לשנות בהגדרות האפליקציה ← סוללה ← ללא הגבלה", Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("לא עכשיו", (d, w) -> onRecordClicked())
                .show();
        return true;
    }

    // ---------------------------------------------------------------- upload

    private void pickFiles() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"audio/*", "video/*", "application/ogg"});
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(i, REQ_PICK);
        } catch (Exception e) {
            Toast.makeText(this, "לא נמצא בוחר קבצים", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK || resultCode != RESULT_OK || data == null) return;
        List<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null) {
            for (int k = 0; k < data.getClipData().getItemCount(); k++) uris.add(data.getClipData().getItemAt(k).getUri());
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        importUris(uris);
    }

    /** Files shared into the app, e.g. a WhatsApp voice message → Share → פתקול. */
    @SuppressWarnings("deprecation")
    private void handleShare(Intent intent) {
        if (intent == null) return;
        List<Uri> uris = new ArrayList<>();
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            Uri u = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) uris.add(u);
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction())) {
            ArrayList<Uri> list = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (list != null) uris.addAll(list);
        }
        if (uris.isEmpty()) return;
        intent.setAction(null); // don't import again on rotation
        importUris(uris);
    }

    private void importUris(List<Uri> uris) {
        if (uris.isEmpty()) return;
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 3);
        }
        Toast.makeText(this, uris.size() == 1 ? "מעלה את הקובץ…" : "מעלה " + uris.size() + " קבצים…", Toast.LENGTH_SHORT).show();
        Context app = getApplicationContext();
        new Thread(() -> {
            int ok = 0;
            String error = null;
            for (Uri u : uris) {
                NoteStore.Note n = new NoteStore.Note();
                n.id = UUID.randomUUID().toString();
                n.created = System.currentTimeMillis();
                n.title = displayName(u);
                File dst = NoteStore.importFile(app, n.id);
                try (InputStream in = getContentResolver().openInputStream(u);
                     OutputStream out = new FileOutputStream(dst)) {
                    if (in == null) throw new Exception("אין גישה לקובץ");
                    byte[] buf = new byte[256 * 1024];
                    int r;
                    while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
                    n.status = NoteStore.ST_IMPORTING;
                    n.progress = 0;
                    NoteStore.save(app, n);
                    ok++;
                } catch (Exception e) {
                    //noinspection ResultOfMethodCallIgnored
                    dst.delete();
                    error = e.getMessage();
                }
            }
            final int count = ok;
            final String err = error;
            runOnUiThread(() -> {
                if (count > 0) WorkService.start(this, WorkService.ACTION_PROCESS);
                if (err != null) Toast.makeText(this, "חלק מהקבצים לא נטענו: " + err, Toast.LENGTH_LONG).show();
                lastListSignature = "";
                refreshList();
            });
        }).start();
    }

    private String displayName(Uri u) {
        String name = null;
        try (Cursor c = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) name = c.getString(0);
        } catch (Exception ignored) {
        }
        if (name == null) name = u.getLastPathSegment();
        if (name == null || name.isEmpty()) return "קובץ שהועלה";
        int dot = name.lastIndexOf('.');
        if (dot > 0) name = name.substring(0, dot);
        return name;
    }

    // ---------------------------------------------------------------- list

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
            if (n.category != null && !n.category.isEmpty() && NoteStore.ST_DONE.equals(n.status)) {
                TextView chip = Ui.text(c, n.category, 12, Ui.ACCENT_DARK, true);
                chip.setBackground(Ui.rounded(c, 0x22E4572E, 10));
                chip.setPadding(Ui.dp(c, 9), Ui.dp(c, 3), Ui.dp(c, 9), Ui.dp(c, 3));
                LinearLayout.LayoutParams lp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.setMarginStart(Ui.dp(c, 8));
                top.addView(chip, lp);
            }
            card.addView(top);

            String status = statusText(n);
            if (!status.isEmpty()) {
                TextView st = Ui.text(c, status, 14, Ui.ACCENT_DARK, false);
                card.addView(st, Ui.lpMargin(c, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 6));
            } else {
                String preview = n.body.replace('\n', ' ');
                TextView b = Ui.text(c, preview, 14, Ui.INK, false);
                b.setMaxLines(2);
                b.setAlpha(0.8f);
                card.addView(b, Ui.lpMargin(c, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 6));
            }

            String meta = Ui.date(c, n.created);
            if (n.durationMs > 0) meta += "  ·  " + Ui.duration(n.durationMs);
            TextView d = Ui.text(c, meta, 12, Ui.MUTED, false);
            card.addView(d, Ui.lpMargin(c, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 8));

            wrap.addView(card, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return wrap;
        }
    }
}
