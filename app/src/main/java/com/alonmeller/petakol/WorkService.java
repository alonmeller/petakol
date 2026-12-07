package com.alonmeller.petakol;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.Process;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.util.List;

/**
 * Foreground service that keeps recording with the screen off, for as long as needed,
 * and afterwards transcribes and summarizes on the phone. Nothing is sent anywhere.
 */
public class WorkService extends Service {

    public static final String ACTION_START = "petakol.START";
    public static final String ACTION_STOP = "petakol.STOP";
    public static final String ACTION_PROCESS = "petakol.PROCESS";

    private static final String CH_WORK = "work";
    private static final String CH_DONE = "done";
    private static final int NOTIF_ID = 1;
    private static final long MIN_FREE_BYTES = 300L * 1024 * 1024;

    // Read by the screens to show live state.
    public static volatile boolean recording = false;
    public static volatile long recordStart = 0;
    public static volatile String recordingId = null;
    public static volatile String processingId = null;
    public static volatile String stopReason = null;

    private static volatile boolean processing = false;
    private volatile boolean stopRecording = false;
    private PowerManager.WakeLock wakeLock;

    public static void start(Context c, String action) {
        Intent i = new Intent(c, WorkService.class).setAction(action);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
        else c.startService(i);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CH_WORK, "הקלטה ועיבוד", NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(new NotificationChannel(CH_DONE, "פתקים מוכנים", NotificationManager.IMPORTANCE_DEFAULT));
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "petakol:work");
        wakeLock.setReferenceCounted(false);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_PROCESS;
        if (ACTION_START.equals(action)) {
            if (!recording) startRecording();
            else goForeground();
        } else if (ACTION_STOP.equals(action)) {
            goForeground();
            stopRecording = true;
            if (!recording) maybeStop();
        } else {
            goForeground();
            kickProcessing();
        }
        return START_STICKY;
    }

    // ---------------------------------------------------------------- notification

    private void goForeground() {
        Notification n = buildNotification();
        if (Build.VERSION.SDK_INT >= 29) {
            int type = ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC;
            if (recording && Build.VERSION.SDK_INT >= 30) type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
            startForeground(NOTIF_ID, n, type);
        } else {
            startForeground(NOTIF_ID, n);
        }
        if (!wakeLock.isHeld()) wakeLock.acquire(12 * 60 * 60 * 1000L);
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = new Notification.Builder(this, CH_WORK)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentIntent(pi)
                .setOngoing(true)
                .setOnlyAlertOnce(true);
        if (recording) {
            PendingIntent stop = PendingIntent.getService(this, 1,
                    new Intent(this, WorkService.class).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE);
            b.setContentTitle("🎙 פתקול מקליט")
                    .setContentText("ההקלטה ממשיכה גם כשהמסך כבוי")
                    .setUsesChronometer(true)
                    .setWhen(recordStart)
                    .setShowWhen(true)
                    .addAction(new Notification.Action.Builder(null, "⏹ סיום", stop).build());
        } else {
            NoteStore.Note n = processingId != null ? NoteStore.get(this, processingId) : null;
            String text = "מכין…";
            if (n != null) {
                if (NoteStore.ST_IMPORTING.equals(n.status)) text = "מכין את הקובץ — " + n.progress + "%";
                else if (NoteStore.ST_TRANSCRIBING.equals(n.status)) text = "מתמלל על הטלפון — " + n.progress + "%";
                else if (NoteStore.ST_SUMMARIZING.equals(n.status)) text = "כותב את הפתק — " + n.progress + "%";
            }
            b.setContentTitle("פתקול מעבד הקלטה").setContentText(text);
            if (n != null) b.setProgress(100, n.progress, false);
        }
        return b.build();
    }

    private void updateNotification() {
        getSystemService(NotificationManager.class).notify(NOTIF_ID, buildNotification());
    }

    private void notifyDone(NoteStore.Note n, String text) {
        Intent open = new Intent(this, NoteActivity.class).putExtra(NoteActivity.EXTRA_ID, n.id);
        PendingIntent pi = PendingIntent.getActivity(this, n.id.hashCode(), open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification notif = new Notification.Builder(this, CH_DONE)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(text)
                .setContentText(n.title)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build();
        getSystemService(NotificationManager.class).notify(n.id.hashCode(), notif);
    }

    private void maybeStop() {
        if (!recording && !processing) {
            if (wakeLock.isHeld()) wakeLock.release();
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
        }
    }

    // ---------------------------------------------------------------- recording

    private void startRecording() {
        NoteStore.Note note = NoteStore.create(this);
        note.status = NoteStore.ST_RECORDING;
        note.title = "הקלטה";
        NoteStore.save(this, note);
        recordingId = note.id;
        recordStart = System.currentTimeMillis();
        stopReason = null;
        stopRecording = false;
        recording = true;
        goForeground();
        new Thread(() -> recordLoop(note), "petakol-rec").start();
    }

    private void recordLoop(NoteStore.Note note) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        File out = NoteStore.audioFile(this, note.id);
        int rate = Transcriber.RATE;
        int min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        int bufBytes = Math.max(min * 4, rate); // ≥ 0.5 s
        AudioRecord rec = null;
        long bytes = 0;
        try {
            //noinspection MissingPermission
            rec = new AudioRecord(MediaRecorder.AudioSource.MIC, rate,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufBytes);
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) throw new Exception("המיקרופון לא זמין");
            rec.startRecording();
            byte[] buf = new byte[rate / 5 * 2]; // 200 ms
            long lastFlush = System.currentTimeMillis();
            long lastSpaceCheck = 0;
            int errors = 0;
            try (FileOutputStream fos = new FileOutputStream(out, true);
                 BufferedOutputStream bos = new BufferedOutputStream(fos, 64 * 1024)) {
                while (!stopRecording) {
                    int r = rec.read(buf, 0, buf.length);
                    if (r > 0) {
                        bos.write(buf, 0, r);
                        bytes += r;
                        errors = 0;
                    } else if (r < 0 && ++errors > 50) {
                        throw new Exception("המיקרופון הפסיק להגיב");
                    }
                    long now = System.currentTimeMillis();
                    if (now - lastFlush > 3000) {
                        bos.flush();
                        fos.getFD().sync();
                        lastFlush = now;
                    }
                    if (now - lastSpaceCheck > 10000) {
                        lastSpaceCheck = now;
                        if (getFilesDir().getUsableSpace() < MIN_FREE_BYTES) {
                            stopReason = "ההקלטה נעצרה כי כמעט נגמר המקום בטלפון";
                            break;
                        }
                        if (NoteStore.isDeleted(note.id)) break;
                    }
                }
                bos.flush();
            }
        } catch (Exception e) {
            stopReason = "ההקלטה נעצרה: " + e.getMessage();
        } finally {
            if (rec != null) {
                try { rec.stop(); } catch (Exception ignored) {}
                rec.release();
            }
        }

        note.durationMs = bytes / 2 * 1000 / rate;
        note.status = NoteStore.ST_PENDING;
        note.progress = 0;
        note.title = "הקלטה";
        NoteStore.save(this, note);
        recording = false;
        recordingId = null;
        if (stopReason != null) notifyDone(note, stopReason);
        updateNotification();
        kickProcessing();
    }

    // ---------------------------------------------------------------- processing

    private synchronized void kickProcessing() {
        if (processing) return;
        processing = true;
        new Thread(this::processLoop, "petakol-ai").start();
    }

    private void processLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
        try {
            while (true) {
                NoteStore.Note next = nextJob();
                if (next == null) break;
                if (NoteStore.ST_IMPORTING.equals(next.status)) {
                    processingId = next.id;
                    try {
                        importAudio(next);
                    } catch (InterruptedException stopped) {
                        // deleted mid-way
                    } catch (Throwable t) {
                        if (!NoteStore.isDeleted(next.id)) {
                            next.status = NoteStore.ST_ERROR;
                            next.error = "לא הצלחתי לקרוא את הקובץ: " + (t.getMessage() != null ? t.getMessage() : t.toString());
                            NoteStore.save(this, next);
                        }
                    }
                    processingId = null;
                    continue;
                }
                if (!Models.allReady(this)) {
                    NoteStore.save(this, next);
                    notifyDone(next, "כדי לתמלל, הורידו את המודלים במסך ההגדרות");
                    break;
                }
                processingId = next.id;
                try {
                    process(next);
                } catch (InterruptedException stopped) {
                    // deleted mid-way
                } catch (Throwable t) {
                    if (!NoteStore.isDeleted(next.id)) {
                        next.status = NoteStore.ST_ERROR;
                        next.error = t.getMessage() != null ? t.getMessage() : t.toString();
                        if (next.title.isEmpty() || next.title.startsWith("הקלטה")) next.title = "העיבוד נכשל";
                        NoteStore.save(this, next);
                    }
                }
                processingId = null;
            }
        } finally {
            processing = false;
            processingId = null;
            new android.os.Handler(getMainLooper()).post(this::maybeStop);
        }
    }

    /** Next note that still needs work: uploads to convert first, then the oldest waiting note. */
    private NoteStore.Note nextJob() {
        List<NoteStore.Note> all = NoteStore.all(this);
        for (int i = all.size() - 1; i >= 0; i--) {
            if (NoteStore.ST_IMPORTING.equals(all.get(i).status)) return all.get(i);
        }
        for (int i = all.size() - 1; i >= 0; i--) {
            NoteStore.Note n = all.get(i);
            if (n.id.equals(recordingId)) continue;
            if (NoteStore.ST_PENDING.equals(n.status) || NoteStore.ST_TRANSCRIBING.equals(n.status)
                    || NoteStore.ST_SUMMARIZING.equals(n.status)) return n;
        }
        return null;
    }

    /** Converts an uploaded file into the app's audio format (no models needed). */
    private void importAudio(NoteStore.Note note) throws Exception {
        File src = NoteStore.importFile(this, note.id);
        if (!src.exists()) throw new Exception("הקובץ שהועלה לא נמצא");
        File dst = NoteStore.audioFile(this, note.id);
        updateNotification();
        long dur = AudioImporter.convert(src, dst, pct -> {
            if (NoteStore.isDeleted(note.id)) return false;
            if (pct != note.progress) {
                note.progress = pct;
                if (pct % 5 == 0) { NoteStore.save(this, note); updateNotification(); }
            }
            return true;
        });
        //noinspection ResultOfMethodCallIgnored
        src.delete();
        note.durationMs = dur;
        note.status = NoteStore.ST_PENDING;
        note.progress = 0;
        NoteStore.save(this, note);
    }

    private void process(NoteStore.Note note) throws Exception {
        if (!NoteStore.ST_SUMMARIZING.equals(note.status)) {
            note.status = NoteStore.ST_TRANSCRIBING;
            NoteStore.save(this, note);
            updateNotification();
            boolean done = Transcriber.run(this, note, n -> {
                updateNotification();
                return !NoteStore.isDeleted(n.id);
            });
            if (!done) throw new InterruptedException();
            note.status = NoteStore.ST_SUMMARIZING;
            note.progress = 0;
            NoteStore.save(this, note);
        }
        updateNotification();
        NoteWriter.run(this, note, pct -> {
            if (NoteStore.isDeleted(note.id)) return false;
            note.progress = pct;
            NoteStore.save(this, note);
            updateNotification();
            return true;
        });
        note.status = NoteStore.ST_DONE;
        note.progress = 100;
        note.error = "";
        NoteStore.save(this, note);
        if (!Models.prefs(this).getBoolean("keep_audio", true)) {
            //noinspection ResultOfMethodCallIgnored
            NoteStore.audioFile(this, note.id).delete();
        }
        notifyDone(note, "📝 הפתק מוכן");
    }

    /** Called from the app when it starts: fixes notes left mid-recording by a crash, resumes work. */
    public static void resumeIfNeeded(Context c) {
        boolean work = false;
        for (NoteStore.Note n : NoteStore.all(c)) {
            if (NoteStore.ST_RECORDING.equals(n.status) && !recording) {
                File f = NoteStore.audioFile(c, n.id);
                n.durationMs = f.length() / 2 * 1000 / Transcriber.RATE;
                n.status = NoteStore.ST_PENDING;
                n.title = "הקלטה";
                NoteStore.save(c, n);
            }
            if (NoteStore.ST_IMPORTING.equals(n.status)) work = true;
            if ((NoteStore.ST_PENDING.equals(n.status) || NoteStore.ST_TRANSCRIBING.equals(n.status)
                    || NoteStore.ST_SUMMARIZING.equals(n.status)) && Models.allReady(c)) work = true;
        }
        if (work && !processing && !recording) start(c, ACTION_PROCESS);
    }
}
