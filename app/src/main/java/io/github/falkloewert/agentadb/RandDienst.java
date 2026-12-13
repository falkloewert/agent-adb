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
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.RuntimeShader;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.RoundedCorner;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Toast;
import java.io.File;

/** Leuchtrand um den ganzen Bildschirm. Start: am start-foreground-service ... --es zustand liest|arbeitet|gleich|frage|halt|fertig|aus
 *  (leerlauf und haengt setzt die App selbst: 20 s bzw. 5 min nach dem letzten Lebenszeichen im Zustand arbeitet).
 *  liest: Agent liest nur (dumpsys, Screenshot), der Nutzer darf das Gerät benutzen: kein Rand, nur die graue Blase.
 *  halt: der Nutzer hat das Gerät (Blase, Knopf „Ich brauch das Gerät“ oder Anruf), der Agent wartet.
 *  --es fid <id> (mit zustand): Frage-ID von agent-adb start, zeigt die Blase (Blase.java) bis fertig/aus.
 *  --ez lebt true (ohne zustand): Lebenszeichen, setzt die Uhr zurück, aus leerlauf/haengt wird wieder arbeitet.
 *  --ez finger true (ohne zustand): der Finger des Nutzers liegt noch (Wischen), die Blase zeigt das Tipp-Zeichen von vorn.
 *  --es frage <text> (mit zustand frage): Frage als Sprechblase an der Blase (Knöpfe Weiter, Brauch Gerät, Abbrechen).
 *  --ez blitz true: einmal weißes Aufblitzen über den ganzen Bildschirm (nach einem Screenshot).
 *  Optional --es ansage <datei> (ohne zustand: Rand bleibt, wie er ist): spielt Android/data/io.github.falkloewert.agentadb/files/<datei> ab (per adb push abgelegt),
 *  Ob und wie laut, stellt der Nutzer in der App ein (Einstellungen: stimme, Standard an; lautstaerke_handy, Standard an:
 *  Medienlautstärke des Handys bleibt, wie sie ist; aus: lautstaerke 0-100, Standard 80, nur für die Ansage). */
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
    /** Test aus der App (--ez test true): endet nach 3 s, jeder echte Zustand löst ihn ab. Solange ein Agent den Rand hat,
     *  lehnt der Dienst Tests ab. */
    static volatile boolean testlauf;
    /** Test von Blase und Rand auf der Seite Aussehen (--ez blasentest true mit test und fid): bleibt, bis die Seite zugeht
     *  (sie schickt aus), höchstens 10 min. */
    static volatile boolean blasentest;
    private final Runnable testWeiter = () -> zeige("arbeitet"); // Test: nach Countdown, Fertig, Ablauf weiter wie ein Agent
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
        if (z != null && intent.getBooleanExtra("test", false) && aktuell != null && !testlauf) {
            log("test abgelehnt, ein Agent hat den Rand"); // die App fragt nur jede Sekunde ab, ob ein Agent dran ist
            return START_NOT_STICKY;
        }
        if (z != null) { // neuer Zustand: geplantes Ende gilt nicht mehr. Nur Ansage: Rand und Ende bleiben, wie sie sind
            handler.removeCallbacksAndMessages(null);
            endet = false;
            testlauf = intent.getBooleanExtra("test", false);
            blasentest = testlauf && intent.getBooleanExtra("blasentest", false);
        }
        if (intent != null) ansage(intent.getStringExtra("ansage"));
        if (z == null && view != null) {
            if (intent.getBooleanExtra("lebt", false) && !testlauf && zustand.matches("arbeitet|leerlauf|haengt")) { // Test zeigt seinen Zustand fest
                if (!zustand.equals("arbeitet")) zeige("arbeitet");
                wach();
            }
            if (intent.getBooleanExtra("blitz", false)) view.blitz();
            // Die Blase sieht nur den Anfang einer Geste: die adb-Hülle meldet jede Sekunde, solange der Finger noch liegt (Wischen)
            if (intent.getBooleanExtra("finger", false) && !testlauf && blase != null) blase.beruehrt();
            return START_NOT_STICKY;
        }
        if (z == null || z.equals("aus") || !Settings.canDrawOverlays(this)) {
            randWeg();
            beenden();
            return START_NOT_STICKY;
        }
        if (view == null) {
            view = new RandView(this);
            view.setVisibility(View.GONE); // zeige() lässt ihn von der Kante her wachsen
            android.content.Context ebene = Bedienhilfe.ebene(this);
            WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                    Bedienhilfe.typ(ebene),
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                            | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                    PixelFormat.TRANSLUCENT);
            p.alpha = 0.8f; // mehr blockiert ab Android 12 Berührungen darunter
            p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            p.setFitInsetsTypes(0); // sonst endet der Rand über der Navigationsleiste
            ebene.getSystemService(WindowManager.class).addView(view, p);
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
        if (blasentest && intent.getBooleanExtra("finger", false)) blase.beruehrt();
        // Im Test schickt kein agent-adb den nächsten Zustand: nach dem Countdown arbeitet er wieder, wie nach einem echten
        if (blasentest && z.equals("gleich")) handler.postDelayed(testWeiter, 5000);
        if (testlauf) handler.postDelayed(() -> { randWeg(); beenden(); }, blasentest ? 600_000 : 3000);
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
        if (z.equals("abgelaufen")) { // Pause zu lang, Agent gestoppt: nur still in die Leiste, kein Ton, kein Toast
            blase.weg();
            Meldung.abgelaufen(this, (int) (Blase.PAUSE_MAX / 60_000));
            if (blasentest) handler.postDelayed(testWeiter, 3000); // die Seite ist noch offen: Test geht weiter
            return;
        }
        handler.removeCallbacks(zurPause);
        handler.removeCallbacks(zuHaengt);
        handler.removeCallbacks(testWeiter); // Tipp im Countdown: Halt bleibt, bis der Nutzer weitermacht
        zeige(z);
        if (testlauf) return; // im Test keine Uhr bis Leerlauf und Hängt, der gewählte Zustand bleibt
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
        if (z.equals("gleich")) dauer = 300;
        if (z.equals("frage")) dauer = 800;
        if (z.equals("haengt")) dauer = 3000;
        if (z.equals("fertig")) { // im Test geht es danach weiter, die Seite zum Einstellen ist ja noch offen
            if (blasentest) handler.postDelayed(testWeiter, 2500);
            else handler.postDelayed(this::beenden, 2500);
        }
        view.zustand(z);
        if (blase.fid != null) {
            if (z.equals("fertig")) blase.weg();
            else blase.zeige(z);
        }
        if (wieder) return;
        if (puls != null) puls.cancel();
        if (z.equals("liest")) { // Der Nutzer benutzt das Gerät, die Blase reicht
            RandView v = view;
            if (v.getVisibility() == View.VISIBLE && !v.verschwindet()) v.verschwindet(() -> v.setVisibility(View.GONE));
            return;
        }
        if (view.getVisibility() != View.VISIBLE) view.setAlpha(1f); // nach dem Blinken stand sie auf 0
        if (view.getVisibility() != View.VISIBLE || view.verschwindet()) view.erscheint();
        view.setVisibility(View.VISIBLE);
        if (z.matches("halt|frage")) {
            // Der Nutzer bedient das Gerät. Ein sichtbares Fenster darüber verwirft bei Apps mit filterTouchesWhenObscured
            // (Passwort-Manager) jeden Tipp: dreimal aufblinken, dann weg, die Blase zeigt den Zustand weiter
            puls = ValueAnimator.ofFloat(1f, 0f);
            puls.setDuration(300);
            puls.setRepeatMode(ValueAnimator.REVERSE);
            puls.setRepeatCount(4); // 1→0→1→0→1→0
            puls.addUpdateListener(a -> view.setAlpha((float) a.getAnimatedValue()));
            puls.setCurrentFraction(1f - view.getAlpha()); // von der aktuellen Deckkraft aus, kein Sprung
            puls.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator a) { // auch bei cancel: dann gilt schon der neue Zustand
                    if (view != null && zustand.matches("halt|frage")) view.setVisibility(View.GONE);
                }
            });
            puls.start();
        } else if (z.matches("fertig|leerlauf")) {
            puls = ValueAnimator.ofFloat(view.getAlpha(), z.equals("leerlauf") ? 0.5f : 1f);
            puls.setDuration(300);
            puls.addUpdateListener(a -> view.setAlpha((float) a.getAnimatedValue()));
            puls.start();
        } else {
            puls = ValueAnimator.ofFloat(1f, 0.35f);
            puls.setDuration(dauer / 2);
            puls.setRepeatMode(ValueAnimator.REVERSE);
            puls.setRepeatCount(ValueAnimator.INFINITE);
            puls.addUpdateListener(a -> view.setAlpha((float) a.getAnimatedValue()));
            puls.setCurrentFraction(Math.max(0f, Math.min(1f, (1f - view.getAlpha()) / 0.65f))); // ohne Sprung weiter
            puls.start();
        }
    }

    /** Als Medienton: kommt bei „Nicht stören“ durch und bei Kopfhörern nur dort, Musik wird nur leiser. */
    private void ansage(String name) {
        SharedPreferences ein = getSharedPreferences("einstellungen", MODE_PRIVATE);
        if (name == null || !ein.getBoolean("stimme", true)) return;
        File f = new File(getExternalFilesDir(null), new File(name).getName());
        if (!f.exists()) return;
        stopAnsage();
        AudioManager am = getSystemService(AudioManager.class);
        if (!ein.getBoolean("lautstaerke_handy", true)) {
            alteLautstaerke = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(max * Math.min(ein.getInt("lautstaerke", 80), 100) / 100f), 0);
        }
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
        if (view != null) {
            RandView v = view;
            WindowManager wm = getSystemService(WindowManager.class);
            Runnable weg = () -> { if (v.isAttachedToWindow()) wm.removeView(v); };
            if (v.getVisibility() != View.VISIBLE) weg.run();
            else { // schrumpft zur Kante, auch wenn der Dienst schon endet
                v.verschwindet(weg);
                new Handler(Looper.getMainLooper()).postDelayed(weg, 1000); // falls kein Bild mehr kommt (Bildschirm aus)
            }
        }
        view = null;
    }

    @Override
    public void onDestroy() {
        aktuell = null;
        testlauf = blasentest = false;
        handler.removeCallbacksAndMessages(null);
        stopAnsage();
        randWeg();
    }

    @Override
    public IBinder onBind(Intent i) { return null; }

    static final int DICKE = 6, ECKEN = 44, WELLEN = 50; // Standard der Einstellungen: dp, dp (nur ohne Displayecken), Prozent
    /** Feinabstimmung des Shaders: Tempo der Bewegung und Stärke des Leuchtens (1 = wie am Referenzgerät gemessen). */
    static final float TEMPO = 1f, STAERKE = 1f;

    /** Leuchten ab Android 13 als AGSL-Shader über den ganzen Bildschirm, innen durchsichtig. Abstand zum Rand per
     *  SDF eines abgerundeten Rechtecks (Ecken ohne Überlappung), Abfall exponentiell, Dithering gegen Stufen.
     *  uMode 0 Wabern: überlagerte Sinuswellen (ganzzahlig viele um den Rand, darum keine Naht) und langsames FBM
     *  heben und senken das Leuchten wie Wellen, Abfall gaußförmig. uMode 1 Spikes: Grundleuchten wie ein Band, darüber Zacken senkrecht
     *  zur Kante bis 20 % der kurzen Bildschirmseite (unabhängig von der Dicke), spitz auslaufend. uWave = wie stark. Farbe bleibt die des Zustands, nur heller und dunkler. */
    private static final String SHADER = """
            uniform float2 uSize;
            uniform float uRadius;
            uniform float uWidth;
            uniform float uTime;
            uniform float uSpeed;
            uniform float uWave;
            uniform float uIntensity;
            uniform int uMode;
            uniform float3 uColor;
            uniform float3 uColorAlt;
            uniform float uFront;
            uniform float uFrontB;
            uniform float uSpikeLen;
            uniform float uDp;
            uniform float uSpikeMin;
            uniform float uMix;

            float sdRoundBox(float2 p, float2 b, float r) {
                float2 q = abs(p) - b + float2(r);
                return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
            }
            float hash(float2 p) { return fract(sin(dot(p, float2(127.1, 311.7))) * 43758.5453); }
            float noise(float2 p) {
                float2 i = floor(p);
                float2 f = fract(p);
                float2 u = f * f * (3.0 - 2.0 * f);
                return mix(mix(hash(i), hash(i + float2(1.0, 0.0)), u.x),
                           mix(hash(i + float2(0.0, 1.0)), hash(i + float2(1.0, 1.0)), u.x), u.y);
            }
            float fbm(float2 p) {
                float v = 0.0;
                float a = 0.5;
                for (int i = 0; i < 4; i++) { v += a * noise(p); p = p * 2.03 + float2(1.7, 9.2); a *= 0.5; }
                return v;
            }
            half4 main(float2 xy) {
                float2 m = uSize * 0.5;
                float d = -sdRoundBox(xy - m, m, uRadius);
                float sw = max(uWidth, uSpikeMin);
                if (d > (uMode == 1 ? max(sw * 5.0, uSpikeLen * uWave + uWidth) : uWidth * 4.0)) return half4(0.0);
                float2 q = (xy - m) / uSize;
                float a = atan(q.y, q.x);
                float2 ring = float2(cos(a), sin(a));
                float t = uTime * uSpeed;
                float core = 0.5 * exp(-d / max(uWidth * 0.04, 1.0));
                float glow;
                float hell;
                if (uMode == 0) {
                    float slow = fbm(ring * 1.2 + float2(t * 0.05, -t * 0.04)) * 2.0 - 0.94;
                    float wave = 0.4 * sin(4.0 * a - t * 0.9) + 0.3 * sin(7.0 * a + t * 0.6 + 1.3)
                               + 0.2 * sin(3.0 * a - t * 0.4 + 2.1) + 0.5 * slow;
                    float w = uWidth * max(0.25, 1.0 + uWave * 0.5 * wave);
                    float x = d / w; // gaußförmig: hinter der Wellenfront schnell null, sonst zeigt der lange Schwanz die Winkel als Strahlen zur Mitte
                    glow = exp(-x * x * 3.0) + 0.25 * exp(-x * 4.0) + core;
                    hell = 1.0 + 0.35 * uWave * wave;
                } else {
                    // Spikes senkrecht zur Kante: Rauschen entlang der Kante (oben/unten nach x, links/rechts nach y, an den
                    // Ecken überblendet), Länge nach dem Regler, nicht nach der Dicke; laufen spitz aus wie Flammen
                    float f = 1.0 / (45.0 * uDp);
                    float ex = m.x - abs(xy.x - m.x);
                    float ey = m.y - abs(xy.y - m.y);
                    float oben = xy.y < m.y ? 0.0 : 37.0;
                    float seite = xy.x < m.x ? 71.0 : 113.0;
                    float nH = 0.65 * noise(float2(xy.x * f + t * 0.15 + oben, t * 0.4 + oben)) + 0.35 * noise(float2(xy.x * f * 2.3 + oben, t * 0.7));
                    float nV = 0.65 * noise(float2(xy.y * f - t * 0.15 + seite, t * 0.4 + seite)) + 0.35 * noise(float2(xy.y * f * 2.3 + seite, t * 0.7));
                    float n = mix(nH, nV, smoothstep(-40.0 * uDp, 40.0 * uDp, ey - ex));
                    float spike = pow(clamp((n - 0.45) * 2.5, 0.0, 1.0), 1.2);
                    float x = d / (uWidth * 0.8);
                    float grund = 0.8 * exp(-x * x * 3.0); // Grundleuchten des Rands, wächst mit der Dicke
                    float len = uSpikeLen * uWave * spike + uWidth * 0.5;
                    float flamme = pow(clamp(1.0 - d / max(len, 1.0), 0.0, 1.0), 1.2);
                    float glowNeu = grund + flamme * min(spike * 1.5, 1.0) + core;
                    float hellNeu = 0.8 + 0.5 * spike * flamme;
                    // Sog von früher: FBM-Zacken strahlenförmig zur Mitte, Lichtbänder laufen nach innen. Bei dickem Rand und
                    // vielen Spikes (uMix gegen 1) genau dieser Look, bei dünnem oder wenig die Zacken senkrecht zur Kante
                    float2 warp = float2(fbm(ring * 2.0 + t * 0.1), fbm(ring * 2.0 - t * 0.08 + 4.0));
                    float na = fbm(ring * 4.5 + warp * 2.0 + float2(t * 0.3, -t * 0.25));
                    float spikeAlt = pow(clamp(na * 1.8 - 0.4, 0.0, 1.0), 1.5);
                    float w = uWidth * 0.5 + sw * uWave * 2.5 * spikeAlt;
                    float sog = 0.7 + 0.3 * sin(d / (sw * 0.2) - t * 5.0);
                    float glowAlt = grund + exp(-d / (w * 0.4)) * sog * spikeAlt * (0.8 + 0.7 * uWave) + core;
                    glow = mix(glowNeu, glowAlt, uMix);
                    hell = mix(hellNeu, 0.8 + 0.5 * spikeAlt, uMix);
                }
                float df = d + (fbm(ring * 3.0 + float2(t * 0.5, 0.0)) - 0.5) * 2.0 * uFrontB; // Front wellig statt gerade
                float3 farbe = mix(uColor, uColorAlt, smoothstep(uFront - uFrontB, uFront + uFrontB, df)); // neue Farbe von der Kante bis zur Front
                float3 col = hell < 1.0 ? farbe * hell : mix(farbe, float3(1.0), min((hell - 1.0) * 0.6, 0.5));
                float alpha = clamp(glow * uIntensity + (hash(xy + fract(uTime)) - 0.5) / 255.0, 0.0, 1.0);
                return half4(half3(col * alpha), half(alpha));
            }
            """;

    static class RandView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint weiss = new Paint();
        private final Paint flaeche = new Paint();
        private RuntimeShader shader; // null vor Android 13: Strich mit Schein (auch wählbar als Stil „strich“)
        private int farbe;
        private String zustand; // die Farbe dazu kommt aus dem Farbschema des Rands (Aussehen.randFarbe)
        private float ecke; // Radius der Displayecken in px, 0 = unbekannt
        private float blitz; // Deckkraft des Aufblitzens, 0 = keins
        private float anteil = 1, von = 1, nach = 1; // Anteil der Dicke beim Erscheinen und Verschwinden, 0..1
        private long seit; // uptime des Starts von von nach nach
        private Runnable danach; // nach dem Verschwinden
        private long dauer = WACHSEN;
        private static final long WACHSEN = 450;
        /** Farbwechsel: mit Shader läuft die neue Farbe als Welle von der Kante nach innen, als Strich wird gemischt. */
        private int farbeAlt;
        private long farbeSeit; // uptime des laufenden Farbwechsels, 0 = keiner
        private String stil; // gezeichneter Stil; ein neuer aus den Einstellungen kommt mit Schrumpfen und Wachsen
        private boolean stilWartet;
        private static final long FARBWECHSEL = 400, WELLE = 700, SCHRUMPFEN = 220;
        private final float dp = getResources().getDisplayMetrics().density;
        /** Stil, Dicke und Wellen stellt der Nutzer in der App ein (Einstellungen: stil wabern|spikes|strich, je Stil dicke_<stil> in dp und wellen_<stil> 0-100; dicke/wellen von früher gelten als Standard; Farbe aus schema_rand, sonst dem Farbschema der Blase), Änderung gilt sofort, auch mitten im Lauf. */
        private final SharedPreferences ein;
        private final SharedPreferences.OnSharedPreferenceChangeListener neu = (e, k) -> { // Feld: Android hält den Hörer nur schwach
            if ("stil".equals(k)) stilWechsel();
            else zustand(zustand);
        };

        RandView(Context c) {
            super(c);
            paint.setStyle(Paint.Style.STROKE);
            ein = c.getSharedPreferences("einstellungen", Context.MODE_PRIVATE);
            stil = ein.getString("stil", "wabern");
            if (Build.VERSION.SDK_INT >= 33) try {
                shader = new RuntimeShader(SHADER);
                flaeche.setShader(shader);
            } catch (IllegalArgumentException e) { // Shader kompiliert auf dem Gerät nicht: einfacher Strich statt Absturz
                log("shader " + e.getMessage());
            }
        }

        @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); ein.registerOnSharedPreferenceChangeListener(neu); }
        @Override protected void onDetachedFromWindow() { ein.unregisterOnSharedPreferenceChangeListener(neu); super.onDetachedFromWindow(); }

        @Override
        public WindowInsets onApplyWindowInsets(WindowInsets i) {
            RoundedCorner rc = Build.VERSION.SDK_INT >= 31 ? i.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT) : null;
            ecke = rc == null ? 0 : rc.getRadius();
            return super.onApplyWindowInsets(i);
        }

        private void stilWechsel() {
            String s = ein.getString("stil", "wabern");
            if (s.equals(stil) || stilWartet) return;
            if (getVisibility() != VISIBLE || verschwindet()) { stil = s; invalidate(); return; }
            animiere(0, () -> { if (nach == 0 && danach == null) animiere(1, null, WACHSEN); }, SCHRUMPFEN);
            stilWartet = true;
        }

        void zustand(String z) {
            zustand = z;
            int neu = Aussehen.randFarbe(ein, z);
            if (neu != farbe && farbe != 0 && getVisibility() == VISIBLE && !verschwindet() && !"liest".equals(z)) {
                farbeAlt = farbeJetzt(false);
                farbeSeit = SystemClock.uptimeMillis();
            }
            farbe = neu;
            invalidate();
        }

        /** Farbe in diesem Bild. welle: false = die Mischfarbe (Strich, oder Start eines neuen Wechsels mitten im alten). */
        private int farbeJetzt(boolean welle) {
            if (farbeSeit == 0) return farbe;
            float t = farbeT();
            if (t >= 1) { farbeSeit = 0; return farbe; }
            postInvalidateOnAnimation();
            return welle ? farbe : mische(farbeAlt, farbe, k(t));
        }

        /** Fortschritt des Farbwechsels 0..1 (≥ 1 = fertig). */
        private float farbeT() {
            long ms = shader != null && !"strich".equals(stil) ? WELLE : FARBWECHSEL;
            return (SystemClock.uptimeMillis() - farbeSeit) / (float) ms;
        }

        private static float k(float t) { return 1 - (1 - t) * (1 - t) * (1 - t); }
        private static int mische(int a, int b, float k) {
            return Color.rgb(Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * k), Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * k),
                    Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * k));
        }

        /** Rand wächst von der Kante nach innen bis zur eingestellten Dicke: schneller Start, weiches Auslaufen. */
        void erscheint() { if (getVisibility() != VISIBLE) anteil = 0; animiere(1, null, WACHSEN); }
        /** Rand schrumpft zur Kante, danach fertig (auch mitten im Wachsen: von der aktuellen Dicke aus). */
        void verschwindet(Runnable fertig) { animiere(0, fertig, WACHSEN); }
        boolean verschwindet() { return nach == 0 && !stilWartet; } // Schrumpfen beim Stilwechsel zählt nicht

        private void animiere(float ziel, Runnable fertig, long ms) {
            if (stilWartet) { stilWartet = false; stil = ein.getString("stil", "wabern"); }
            von = anteil; nach = ziel; seit = SystemClock.uptimeMillis(); danach = fertig; dauer = ms; invalidate();
        }

        /** Anteil der Dicke, 0..1: schneller Start, weiches Auslaufen, in beide Richtungen. */
        private float wachsen() {
            if (anteil == nach) return anteil;
            float t = Math.min(1, (SystemClock.uptimeMillis() - seit) / (float) dauer);
            anteil = von + (nach - von) * (1 - (1 - t) * (1 - t) * (1 - t));
            if (t < 1) postInvalidateOnAnimation(); // Strich zeichnet sonst nicht von selbst neu
            else {
                anteil = nach;
                Runnable r = danach;
                danach = null;
                if (r != null) post(r);
            }
            return anteil;
        }

        void blitz() {
            ValueAnimator a = ValueAnimator.ofFloat(0.6f, 0f);
            a.setDuration(350);
            a.addUpdateListener(x -> { blitz = (float) x.getAnimatedValue(); invalidate(); });
            a.start();
        }

        @Override
        protected void onDraw(Canvas c) {
            float wachsen = wachsen();
            boolean gpu = shader != null && !"strich".equals(stil) && c.isHardwareAccelerated(); // ohne GPU wirft der Shader (am Tablet gesehen): dann Strich
            float t = farbeSeit == 0 ? 1 : Math.min(1, farbeT());
            boolean welle = gpu && t < 1;
            int alt = farbeAlt;
            int f = farbeJetzt(welle);
            zeichne(c, gpu, f, welle ? alt : f, welle ? t : 1, wachsen);
            if (gpu) postInvalidateDelayed(33); // 30 Bilder/s schonen den Akku; ausgeblendet (GONE) ruft Android onDraw nicht, die Schleife ruht
            if (blitz > 0) {
                weiss.setColor(((int) (blitz * 255) << 24) | 0xFFFFFF);
                c.drawRect(0, 0, getWidth(), getHeight(), weiss);
            }
        }

        /** Ein Rand in Farbe f; welle < 1: neue Farbe f läuft von der Kante bis zur Front, dahinter noch alt. */
        private void zeichne(Canvas c, boolean gpu, int f, int alt, float welle, float wachsen) {
            float d = ein.getInt("dicke_" + stil, ein.getInt("dicke", DICKE)) * dp * wachsen, r = ecke > 0 ? ecke : ECKEN * dp;
            if (gpu) {
                shader.setFloatUniform("uSize", getWidth(), getHeight());
                shader.setFloatUniform("uRadius", r);
                shader.setFloatUniform("uWidth", Math.max(d * 2.5f, 0.5f)); // 0 teilt im Shader durch null
                // ponytail: Zeit springt einmal pro Stunde zurück (ein Ruck), hält die Zahlen klein genug für float im Shader
                shader.setFloatUniform("uTime", (SystemClock.uptimeMillis() % 3_600_000) / 1000f);
                shader.setFloatUniform("uSpeed", TEMPO);
                float wellen = ein.getInt("wellen_" + stil, ein.getInt("wellen", WELLEN)) / 100f;
                shader.setFloatUniform("uWave", wellen);
                shader.setFloatUniform("uIntensity", STAERKE);
                boolean spikes = "spikes".equals(stil);
                shader.setIntUniform("uMode", spikes ? 1 : 0);
                shader.setFloatUniform("uColor", Color.red(f) / 255f, Color.green(f) / 255f, Color.blue(f) / 255f);
                shader.setFloatUniform("uColorAlt", Color.red(alt) / 255f, Color.green(alt) / 255f, Color.blue(alt) / 255f);
                float spikeLen = 0.2f * Math.min(getWidth(), getHeight()) * wachsen; // längster Spike bei 100 %
                // Front läuft über den sichtbaren Teil des Leuchtens, nicht über die ganze Reichweite, sonst ist sie im ersten Bild durch
                float weit = Math.max(d * 2.5f * 1.5f, spikes ? spikeLen * wellen * 0.6f : 0), b = weit * 0.3f;
                float e = welle < 0.5f ? 4 * welle * welle * welle : 1 - (float) Math.pow(-2 * welle + 2, 3) / 2; // langsam, schnell, langsam
                shader.setFloatUniform("uFront", welle >= 1 ? 1e6f : -b + e * (weit + 2 * b));
                shader.setFloatUniform("uFrontB", Math.max(b, 1));
                shader.setFloatUniform("uSpikeLen", spikeLen);
                shader.setFloatUniform("uDp", dp);
                shader.setFloatUniform("uSpikeMin", 25 * dp * wachsen);
                int dicke = ein.getInt("dicke_" + stil, ein.getInt("dicke", DICKE));
                shader.setFloatUniform("uMix", (dicke - 2) / 38f * wellen); // 1 = Sog von früher (Dicke und Spikes voll)
                c.drawRect(0, 0, getWidth(), getHeight(), flaeche);
            } else {
                float inset = (d / 2 + 2 * dp) * wachsen;
                RectF rect = new RectF(inset, inset, getWidth() - inset, getHeight() - inset);
                // Schein: zwei breitere, durchsichtige Striche unter dem scharfen Strich, gleich breit bei jeder Dicke
                float[] breite = {d + 16 * dp * wachsen, d + 7 * dp * wachsen, d};
                int[] alpha = {45, 90, 255};
                for (int i = 0; i < 3; i++) {
                    paint.setStrokeWidth(breite[i]);
                    paint.setColor((f & 0x00FFFFFF) | (alpha[i] << 24));
                    c.drawRoundRect(rect, r, r, paint);
                }
            }
        }
    }
}
