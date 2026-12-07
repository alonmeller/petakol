package com.alonmeller.petakol;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public class SettingsActivity extends Activity {

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final TextView[] modelStatus = new TextView[Models.ALL.length];
    private final ProgressBar[] modelBars = new ProgressBar[Models.ALL.length];
    private final Button[] modelButtons = new Button[Models.ALL.length];
    private Button downloadAll;
    private TextView batteryText;
    private boolean starting = false;

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            refreshModels();
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.styleWindow(this);
        SharedPreferences p = Models.prefs(this);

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

        // ---- privacy
        TextView privacy = Ui.text(this,
                "🔒 הכול קורה בתוך הטלפון: ההקלטה, התמלול והסיכום. שום הקלטה או טקסט לא נשלחים לאינטרנט. " +
                "האינטרנט משמש רק פעם אחת, להורדת שני המודלים.", 14, Ui.INK, false);
        privacy.setBackground(Ui.rounded(this, 0x1A2E7D32, 12));
        privacy.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
        privacy.setLineSpacing(0, 1.2f);
        root.addView(privacy, Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 14));

        // ---- models
        section(root, "מודלים על הטלפון",
                "שני מודלים, בערך 3.5 GB יחד. מומלץ להוריד ב-Wi-Fi. ההורדה ממשיכה גם אם סוגרים את האפליקציה.");
        for (int i = 0; i < Models.ALL.length; i++) {
            Models.Spec s = Models.ALL[i];
            LinearLayout box = Ui.column(this);
            box.setBackground(Ui.outlined(this, Ui.CARD, Ui.LINE, 14));
            box.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
            box.addView(Ui.text(this, s.label, 16, Ui.INK, true));
            modelStatus[i] = Ui.text(this, "", 13, Ui.MUTED, false);
            box.addView(modelStatus[i]);
            modelBars[i] = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            modelBars[i].setMax(1000);
            modelBars[i].setVisibility(View.GONE);
            box.addView(modelBars[i], Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 6));
            modelButtons[i] = Ui.button(this, "", Ui.CARD, Ui.INK);
            modelButtons[i].setTextSize(14);
            modelButtons[i].setBackground(Ui.outlined(this, Ui.CARD, Ui.LINE, 12));
            final int idx = i;
            modelButtons[i].setOnClickListener(v -> onModelButton(idx));
            box.addView(modelButtons[i], Ui.lpMargin(this, ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 40), 8));
            root.addView(box, Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 10));
        }
        downloadAll = Ui.button(this, "⬇️  הורדת שני המודלים", Ui.ACCENT, 0xFFFFFFFF);
        downloadAll.setOnClickListener(v -> {
            java.util.List<Models.Spec> missing = new java.util.ArrayList<>();
            for (Models.Spec s : Models.ALL) {
                Models.Status st = Models.status(this, s);
                if (!st.ready && !st.downloading) missing.add(s);
            }
            download(missing.toArray(new Models.Spec[0]));
        });
        root.addView(downloadAll, Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 52), 12));

        // ---- language
        section(root, "שפת הדיבור", null);
        RadioGroup langs = new RadioGroup(this);
        String[][] options = {{"he", "עברית"}, {"auto", "זיהוי אוטומטי (עברית / אנגלית / גרמנית…)"}, {"en", "אנגלית"}};
        String cur = p.getString("lang", "he");
        for (String[] o : options) {
            RadioButton rb = new RadioButton(this);
            rb.setText(o[1]);
            rb.setTextSize(15);
            rb.setTextColor(Ui.INK);
            rb.setId(View.generateViewId());
            rb.setChecked(o[0].equals(cur));
            rb.setOnCheckedChangeListener((b, on) -> { if (on) p.edit().putString("lang", o[0]).apply(); });
            langs.addView(rb);
        }
        root.addView(langs);

        // ---- audio
        section(root, "הקלטות", null);
        CheckBox keep = new CheckBox(this);
        keep.setText("לשמור את ההקלטה אחרי שהפתק נכתב (כ-115MB לשעה)");
        keep.setTextSize(15);
        keep.setTextColor(Ui.INK);
        keep.setChecked(p.getBoolean("keep_audio", true));
        keep.setOnCheckedChangeListener((b, on) -> p.edit().putBoolean("keep_audio", on).apply());
        root.addView(keep);

        // ---- battery
        section(root, "הקלטה ועיבוד עם מסך כבוי",
                "בסמסונג: כדי שהטלפון לא יעצור הקלטה ארוכה, אשרו \"ללא הגבלה\" בסוללה, וודאו שפתקול לא נמצאת ברשימת \"אפליקציות רדומות\".");
        batteryText = Ui.text(this, "", 14, Ui.INK, false);
        root.addView(batteryText);
        Button battery = Ui.button(this, "הגדרות סוללה לפתקול", Ui.CARD, Ui.INK);
        battery.setTextSize(14);
        battery.setBackground(Ui.outlined(this, Ui.CARD, Ui.LINE, 12));
        battery.setOnClickListener(v -> openBattery());
        root.addView(battery, Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 46), 8));

        setContentView(scroll);
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(poll);
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        batteryText.setText(pm.isIgnoringBatteryOptimizations(getPackageName())
                ? "✅ פתקול רשאית לרוץ בלי הגבלת סוללה" : "⚠️ הסוללה עלולה להגביל את פתקול");
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(poll);
    }

    private void section(LinearLayout root, String title, String help) {
        root.addView(Ui.text(this, title, 17, Ui.INK, true),
                Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 26));
        if (help != null) {
            TextView h = Ui.text(this, help, 13, Ui.MUTED, false);
            root.addView(h, Ui.lpMargin(this, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 2));
        }
    }

    private void refreshModels() {
        boolean all = true;
        for (int i = 0; i < Models.ALL.length; i++) {
            Models.Spec s = Models.ALL[i];
            Models.Status st = Models.status(this, s);
            all &= st.ready;
            if (st.ready) {
                modelStatus[i].setText("✅ מותקן · " + Models.mb(st.total));
                modelBars[i].setVisibility(View.GONE);
                modelButtons[i].setText("מחיקה");
            } else if (st.downloading) {
                int per = st.total > 0 ? (int) (1000 * st.done / st.total) : 0;
                modelStatus[i].setText("מוריד… " + Models.mb(st.done) + " מתוך " + Models.mb(st.total));
                modelBars[i].setVisibility(View.VISIBLE);
                modelBars[i].setIndeterminate(st.total <= 0);
                modelBars[i].setProgress(per);
                modelButtons[i].setText("ביטול");
            } else {
                modelStatus[i].setText(st.failed ? "⚠️ ההורדה נכשלה — נסו שוב" : "לא מותקן");
                modelBars[i].setVisibility(View.GONE);
                modelButtons[i].setText("הורדה");
            }
        }
        downloadAll.setVisibility(all ? View.GONE : View.VISIBLE);
        if (all) WorkService.resumeIfNeeded(this);
    }

    private void onModelButton(int i) {
        Models.Spec s = Models.ALL[i];
        Models.Status st = Models.status(this, s);
        if (st.ready || st.downloading) {
            new AlertDialog.Builder(this)
                    .setTitle(st.ready ? "למחוק את המודל?" : "לבטל את ההורדה?")
                    .setMessage(s.label)
                    .setPositiveButton("כן", (d, w) -> { Models.cancelOrDelete(this, s); refreshModels(); })
                    .setNegativeButton("לא", null)
                    .show();
        } else {
            download(s);
        }
    }

    private void download(Models.Spec... specs) {
        if (starting) return;
        starting = true;
        Toast.makeText(this, "מתחיל הורדה…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String err = null;
            try {
                for (Models.Spec s : specs) Models.startDownload(getApplicationContext(), s);
            } catch (Exception e) {
                err = e.getMessage();
            }
            final String error = err;
            runOnUiThread(() -> {
                starting = false;
                if (error != null) Toast.makeText(this, "שגיאה: " + error, Toast.LENGTH_LONG).show();
                refreshModels();
            });
        }).start();
    }

    private void openBattery() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (!pm.isIgnoringBatteryOptimizations(getPackageName())) {
                startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + getPackageName())));
            } else {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName())));
            }
        } catch (Exception e) {
            Toast.makeText(this, "פתחו: הגדרות ← אפליקציות ← פתקול ← סוללה ← ללא הגבלה", Toast.LENGTH_LONG).show();
        }
    }
}
