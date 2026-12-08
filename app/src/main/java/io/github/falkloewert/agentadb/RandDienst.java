package io.github.falkloewert.agentadb;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;
import java.io.File;

/** Leuchtrand um den ganzen Bildschirm. Start: am start-foreground-service ... --es zustand liest|arbeitet|gleich|frage|halt|fertig|aus
 *  (leerlauf und haengt setzt die App selbst: 20 s bzw. 5 min nach dem letzten Lebenszeichen im Zustand arbeitet).
 *  liest: Agent liest nur (dumpsys, Screenshot), der Nutzer darf das Handy benutzen: kein Rand, nur die graue Blase.
 *  halt: der Nutzer hat das Handy (Blase, Knopf „Ich brauch das Handy“ oder Anruf), der Agent wartet.
 *  --es fid <id> (mit zustand): Frage-ID von agent-adb start, zeigt die Blase (Blase.java) bis fertig/aus.
 *  --ez lebt true (ohne zustand): Lebenszeichen, setzt die Uhr zurück, aus leerlauf/haengt wird wieder arbeitet.
 *  --es frage <text> (mit zustand frage): Frage als Sprechblase an der Blase (Knöpfe Weiter, Brauch Handy, Abbrechen).
 *  --ez blitz true: einmal weißes Aufblitzen über den ganzen Bildschirm (nach einem Screenshot).
 *  Optional --es ansage <datei> (ohne zustand: Rand bleibt, wie er ist): spielt Android/data/io.github.falkloewert.agentadb/files/<datei> ab (per adb push abgelegt),
 *  Ob und wie laut, stellt der Nutzer in der App ein (Einstellungen: stimme, lautstaerke 0-100, Standard an und 80). */
public class RandDienst extends Service {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private RandView view;
    private Blase blase;
    private ValueAnimator puls;
    private MediaPlayer player;
    private float[] pegel; // Lautstärke der laufenden Ansage je 40 ms, für die Blase
    private AudioFocusRequest fokus;
    private int alteLautstaerke = -1;
    private boolean endet; // Dienst soll enden, sobald die Ansage fertig ist
    private static final long PAUSE = 20_000, HAENGT = 300_000;
    private String zustand;
    private long lebtSeit; // letztes Lebenszeichen (uptime), für Hängt nach „Weiter“ zurück in den Leerlauf
    /** Zustand des laufenden Rands für die Oberfläche, null = kein Rand. */
    static volatile String aktuell;
    /** Rand kommt vom Knopf „Rand testen“ der App (--ez test true): endet nach 3 s, jeder echte Zustand löst ihn ab. */
    static volatile boolean testlauf;
    private final Runnable zurPause = () -> zeige("leerlauf");
    private final Runnable zuHaengt = () -> zeige("haengt");

    /** Protokoll für Agenten (agent-adb liest es per logcat -s AgentAdb): Tipps, Zustände, Auf-/Zuklappen, Dauer
     *  langer Schritte im Hauptthread. Zeitstempel setzt logcat. */
    static void log(String text) { Log.i("AgentAdb", text); }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        long t0 = SystemClock.uptimeMillis();
        int r = start(intent);
        log("dienst " + (intent == null ? "-" : "zustand=" + intent.getStringExtra("zustand") + " ansage=" + intent.getStringExtra("ansage")
                + " lebt=" + intent.getBooleanExtra("lebt", false)) + " dauer=" + (SystemClock.uptimeMillis() - t0) + "ms");
        return r;
    }

    private int start(Intent intent) {
        // Nach startForegroundService muss startForeground sofort kommen, auch wenn wir gleich wieder enden.
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("rand", getString(R.string.channel_edge), NotificationManager.IMPORTANCE_LOW));
        Notification n = new Notification.Builder(this, "rand")
                .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle(getString(R.string.edge_active)).build();
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);

        String z = intent == null ? null : intent.getStringExtra("zustand");
        if (z != null) { // neuer Zustand: geplantes Ende gilt nicht mehr. Nur Ansage: Rand und Ende bleiben, wie sie sind
            handler.removeCallbacksAndMessages(null);
            endet = false;
            testlauf = intent.getBooleanExtra("test", false);
        }
        if (intent != null) ansage(intent.getStringExtra("ansage"));
        if (z == null && view != null) {
            if (intent.getBooleanExtra("lebt", false) && zustand.matches("arbeitet|leerlauf|haengt")) {
                if (!zustand.equals("arbeitet")) zeige("arbeitet");
                wach();
            }
            if (intent.getBooleanExtra("blitz", false)) view.blitz();
            return START_NOT_STICKY;
        }
        if (z == null || z.equals("aus") || !Settings.canDrawOverlays(this)) {
            randWeg();
            beenden();
            return START_NOT_STICKY;
        }
        if (view == null) {
            view = new RandView(this);
            WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            p.alpha = 0.8f; // mehr blockiert ab Android 12 Berührungen darunter
            p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            getSystemService(WindowManager.class).addView(view, p);
        }
        if (blase == null) blase = new Blase(this, this::vonBlase);
        blase.fid = intent.getStringExtra("fid"); // ohne fid (kein agent-adb start) keine Blase, auch keine alte
        if (blase.fid == null) blase.weg();
        blase.frage = intent.getStringExtra("frage");
        blase.wer = intent.getStringExtra("agent"); // Pause-Karte: wer arbeitet (agent-adb agent())
        blase.zweck = intent.getStringExtra("zweck");
        blase.link = intent.getStringExtra("link");
        blase.setWartet(z.equals("halt")); // halt kommt von hier nur, wenn agent-adb im Halt einen Befehl versucht hat
        sprichtBlase(); // Ansage kam vor der Blase
        zeige(z);
        if (testlauf) handler.postDelayed(() -> { randWeg(); beenden(); }, 3000);
        else if (z.equals("arbeitet") || z.equals("gleich")) wach(); // gleich: bleibt sonst ewig blinkend, wenn agent-adb abbricht
        if (intent.getBooleanExtra("blitz", false)) view.blitz();
        return START_NOT_STICKY;
    }

    /** Der Nutzer hat in der Blase getippt. */
    private void vonBlase(String z) {
        log("blase meldet " + z);
        if (z.equals("aus")) { // abgebrochen: Rand bleibt bis agent-adb end, sofort sagen, dass der Agent aufhört
            blase.weg();
            Toast.makeText(this, getString(R.string.toast_cancelled), Toast.LENGTH_LONG).show();
            return;
        }
        handler.removeCallbacks(zurPause);
        handler.removeCallbacks(zuHaengt);
        zeige(z);
        if (z.equals("arbeitet")) wach();
        if (z.equals("leerlauf")) handler.postDelayed(zuHaengt, Math.max(0, HAENGT - (SystemClock.uptimeMillis() - lebtSeit)));
    }

    /** Uhr bis leerlauf und haengt neu starten. */
    private void wach() {
        lebtSeit = SystemClock.uptimeMillis();
        handler.removeCallbacks(zurPause);
        handler.removeCallbacks(zuHaengt);
        handler.postDelayed(zurPause, PAUSE);
        handler.postDelayed(zuHaengt, HAENGT);
    }

    private void zeige(String z) {
        boolean wieder = z.equals(zustand) && z.matches("halt|frage"); // agent-adb schickt halt wiederholt: nicht neu blinken
        if (!z.equals(zustand)) log("zustand " + zustand + " -> " + z);
        zustand = aktuell = z;
        long dauer = 2000;
        int farbe = 0xFF4C8DFF;
        if (z.equals("gleich")) dauer = 300;
        if (z.equals("frage")) { farbe = 0xFFFF9800; dauer = 800; }
        if (z.equals("leerlauf")) farbe = 0xFFFFFFFF;
        if (z.equals("halt")) farbe = 0xFFB388FF;
        if (z.equals("haengt")) { farbe = 0xFFFF3B30; dauer = 3000; }
        if (z.equals("fertig")) { farbe = 0xFF3DDC84; handler.postDelayed(this::beenden, 2500); }
        view.farbe(farbe);
        if (blase.fid != null) {
            if (z.equals("fertig")) blase.weg();
            else blase.zeige(z);
        }
        if (wieder) return;
        if (puls != null) puls.cancel();
        if (z.equals("liest")) { view.setVisibility(View.GONE); return; } // Der Nutzer benutzt das Handy, die Blase reicht
        view.setVisibility(View.VISIBLE);
        if (z.matches("halt|frage")) {
            // Der Nutzer bedient das Handy. Ein sichtbares Fenster darüber verwirft bei Apps mit filterTouchesWhenObscured
            // (Passwort-Manager) jeden Tipp: dreimal aufblinken, dann weg, die Blase zeigt den Zustand weiter
            puls = ValueAnimator.ofFloat(1f, 0f);
            puls.setDuration(300);
            puls.setRepeatMode(ValueAnimator.REVERSE);
            puls.setRepeatCount(4); // 1→0→1→0→1→0
            puls.addUpdateListener(a -> view.setAlpha((float) a.getAnimatedValue()));
            puls.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator a) { // auch bei cancel: dann gilt schon der neue Zustand
                    if (view != null && zustand.matches("halt|frage")) view.setVisibility(View.GONE);
                }
            });
            puls.start();
        } else if (z.matches("fertig|leerlauf")) {
            view.setAlpha(z.equals("leerlauf") ? 0.5f : 1f);
        } else {
            puls = ValueAnimator.ofFloat(1f, 0.35f);
            puls.setDuration(dauer / 2);
            puls.setRepeatMode(ValueAnimator.REVERSE);
            puls.setRepeatCount(ValueAnimator.INFINITE);
            puls.addUpdateListener(a -> view.setAlpha((float) a.getAnimatedValue()));
            puls.start();
        }
    }

    /** Als Medienton: kommt bei „Nicht stören“ durch und bei Kopfhörern nur dort, Musik wird nur leiser. */
    private void ansage(String name) {
        SharedPreferences ein = getSharedPreferences("einstellungen", MODE_PRIVATE);
        if (name == null || !ein.getBoolean("stimme", true)) return;
        int lautstaerke = ein.getInt("lautstaerke", 80);
        File f = new File(getExternalFilesDir(null), new File(name).getName());
        if (!f.exists()) return;
        stopAnsage();
        AudioManager am = getSystemService(AudioManager.class);
        alteLautstaerke = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(max * Math.min(lautstaerke, 100) / 100f), 0);
        AudioAttributes aa = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
        fokus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(aa).build();
        am.requestAudioFocus(fokus);
        try {
            player = new MediaPlayer();
            player.setAudioAttributes(aa);
            player.setDataSource(f.getPath());
            player.setOnCompletionListener(m -> { stopAnsage(); if (endet) stopSelf(); });
            long t0 = SystemClock.uptimeMillis();
            pegel = pegel(f);
            player.prepare();
            player.start();
            log("ansage " + f.getName() + " dauer=" + (SystemClock.uptimeMillis() - t0) + "ms");
            sprichtBlase();
        } catch (Exception e) {
            stopAnsage();
        }
    }

    private void sprichtBlase() {
        if (blase == null) return;
        MediaPlayer m = player;
        // über das Feld, nicht m: nach release() wirft getCurrentPosition, ein Bild der Blase kann noch nachkommen
        if (m != null && m.isPlaying() && pegel != null) blase.spricht(pegel, () -> player == null ? Integer.MAX_VALUE : player.getCurrentPosition());
        else blase.spricht(null, null);
    }

    /** Lautstärke je 40 ms aus einer WAV mit 16 bit (Piper), 0..1 relativ zur lautesten Stelle. null: anderes Format. */
    static float[] pegel(File f) {
        try {
            java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(java.nio.file.Files.readAllBytes(f.toPath())).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            if (b.getInt(0) != 0x46464952) return null; // "RIFF"
            int kanaele = 0, rate = 0, bits = 0, i = 12;
            while (i + 8 <= b.limit()) {
                int id = b.getInt(i), len = b.getInt(i + 4);
                if (id == 0x20746d66) { kanaele = b.getShort(i + 10); rate = b.getInt(i + 12); bits = b.getShort(i + 22); } // "fmt "
                if (id == 0x61746164 && bits == 16 && kanaele > 0) { // "data"
                    int proFenster = rate * kanaele * 40 / 1000, n = Math.min(len, b.limit() - i - 8) / 2;
                    float[] p = new float[Math.max(1, n / proFenster)];
                    float max = 1;
                    for (int k = 0; k < p.length; k++) {
                        double summe = 0;
                        for (int j = 0; j < proFenster; j++) { double v = b.getShort(i + 8 + 2 * (k * proFenster + j)); summe += v * v; }
                        p[k] = (float) Math.sqrt(summe / proFenster);
                        max = Math.max(max, p[k]);
                    }
                    for (int k = 0; k < p.length; k++) p[k] /= max;
                    return p;
                }
                i += 8 + len + (len & 1);
            }
        } catch (Exception e) {
            // Puls fehlt, Ansage läuft trotzdem
        }
        return null;
    }

    private void stopAnsage() {
        if (player != null) log("ansage aus");
        if (player != null) player.release();
        pegel = null;
        if (blase != null) blase.spricht(null, null);
        player = null;
        AudioManager am = getSystemService(AudioManager.class);
        if (fokus != null) am.abandonAudioFocusRequest(fokus);
        fokus = null;
        if (alteLautstaerke >= 0) am.setStreamVolume(AudioManager.STREAM_MUSIC, alteLautstaerke, 0);
        alteLautstaerke = -1;
    }

    /** Erst die Ansage ausreden lassen, dann den Dienst beenden. */
    private void beenden() {
        endet = true;
        if (player == null || !player.isPlaying()) stopSelf();
    }

    private void randWeg() {
        aktuell = null;
        if (puls != null) puls.cancel();
        if (blase != null) blase.weg();
        if (view != null) getSystemService(WindowManager.class).removeView(view);
        view = null;
    }

    @Override
    public void onDestroy() {
        aktuell = null;
        handler.removeCallbacksAndMessages(null);
        stopAnsage();
        randWeg();
    }

    @Override
    public IBinder onBind(Intent i) { return null; }

    static class RandView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint weiss = new Paint();
        private float blitz; // Deckkraft des Aufblitzens, 0 = keins
        private final float dp = getResources().getDisplayMetrics().density;

        RandView(Context c) {
            super(c);
            paint.setStyle(Paint.Style.STROKE);
        }

        void farbe(int f) { paint.setColor(f); invalidate(); }

        void blitz() {
            ValueAnimator a = ValueAnimator.ofFloat(0.6f, 0f);
            a.setDuration(350);
            a.addUpdateListener(x -> { blitz = (float) x.getAnimatedValue(); invalidate(); });
            a.start();
        }

        @Override
        protected void onDraw(Canvas c) {
            int f = paint.getColor();
            float inset = 5 * dp, r = 44 * dp;
            RectF rect = new RectF(inset, inset, getWidth() - inset, getHeight() - inset);
            // Schein: zwei breitere, durchsichtige Striche unter dem scharfen Strich
            float[] breite = {22 * dp, 13 * dp, 6 * dp};
            int[] alpha = {45, 90, 255};
            for (int i = 0; i < 3; i++) {
                paint.setStrokeWidth(breite[i]);
                paint.setColor((f & 0x00FFFFFF) | (alpha[i] << 24));
                c.drawRoundRect(rect, r, r, paint);
            }
            paint.setColor(f);
            if (blitz > 0) {
                weiss.setColor(((int) (blitz * 255) << 24) | 0xFFFFFF);
                c.drawRect(0, 0, getWidth(), getHeight(), weiss);
            }
        }
    }
}
