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
import android.view.Choreographer;
import android.view.RoundedCorner;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Toast;
import java.io.File;

/** Leuchtrand um den ganzen Bildschirm. Start: am start-foreground-service ... --es zustand liest|arbeitet|gleich|frage|halt|fertig|aus
 *  (leerlauf setzt die App selbst 15 s nach dem letzten Lebenszeichen im Zustand arbeitet, nach 3 min geht sie still zurück
 *  aufs Auge (liest, Meldung „Agent im Hintergrund“): der Agent hat das Gerät vergessen oder arbeitet lange am Rechner).
 *  Den Zustand schreibt sie nach files/zustand: die adb-Hülle zählt nur herunter, wenn er leerlauf ist, und übernimmt aus liest.
 *  20 min ohne jeden Aufruf von agent-adb (Agent abgestürzt, Kontingent leer, `end` vergessen) beendet die App den Lauf selbst:
 *  Blase und Rand weg, stille Meldung, files/zustand „beendet“; die Hülle schickt den Agenten dann zu `agent-adb start`.
 *  liest: Agent liest nur (dumpsys, Screenshot), der Nutzer darf das Gerät benutzen: kein Rand, nur die graue Blase.
 *  halt: der Nutzer hat das Gerät (Blase, Knopf „Ich brauch das Gerät“ oder Anruf), der Agent wartet.
 *  --es fid <id> (mit zustand): Frage-ID von agent-adb start, zeigt die Blase (Blase.java) bis fertig/aus.
 *  --ez lebt true (ohne zustand): Lebenszeichen, setzt die Uhren zurück, aus leerlauf wird wieder arbeitet (liest bleibt liest).
 *  --ez finger true (ohne zustand): der Finger des Nutzers liegt noch (Wischen), die Blase zeigt das Tipp-Zeichen von vorn.
 *  --ez will true (ohne zustand): der Agent wartet, bis der Nutzer aufhört zu tippen: die Blase blinkt dreimal, alle 30 s.
 *  --es frage <text> (mit zustand frage): Frage als Sprechblase an der Blase (Knöpfe Weiter, Brauch Gerät, Abbrechen).
 *  --ez blitz true: einmal weißes Aufblitzen über den ganzen Bildschirm (nach einem Screenshot), dazu kurz der Kamera-Kreis
 *  in der Mitte und unten die Pille „Bildschirm erfasst“ (ErfasstView).
 *  --ez verstecken true|false: Blase und Rand vor einem Screenshot weg (höchstens 10 s), files/versteckt sagt, dass
 *  der Bildschirm ohne sie gezeichnet ist. Unnötig, wo sie ohnehin in keiner Aufnahme stehen (Unsichtbar.java, files/unsichtbar).
 *  --ez imbild true|false: sie doch mit aufnehmen (Arbeit an der Blase, Demos), bis false oder bis der Prozess endet.
 *  --ez aufnahme true|false: der Agent nimmt ein Video auf (schickt der Wächter): Pille „Aufnahme läuft“ bis false,
 *  dann Blitz, Kamera-Kreis und „Video aufgenommen“. Pause oder Trennen: nur „Aufnahme abgebrochen“ (der Wächter stoppt sie).
 *  Trennt der Nutzer (Blase, Meldung, Pause abgelaufen), endet der Lauf sofort: Blase und Rand weg, files/zustand „getrennt“, Ansage
 *  aus --es trennansage <datei> (schickt agent-adb start mit). Jeder spätere Zustand mit derselben fid gilt nicht mehr: der Agent
 *  erfährt es erst bei seinem nächsten Befehl und holte die Blase sonst zurück.
 *  Optional --es ansage <datei> (ohne zustand: Rand bleibt, wie er ist): spielt Android/data/io.github.falkloewert.agentadb/files/<datei> ab (per adb push abgelegt),
 *  Ob und wie laut, stellt der Nutzer in der App ein (Einstellungen: stimme, Standard an; lautstaerke_handy, Standard an:
 *  Medienlautstärke des Handys bleibt, wie sie ist; aus: lautstaerke 0-100, Standard 80, nur für die Ansage). */
public class RandDienst extends Service {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private RandView view;
    private WindowManager viewWm;
    private ErfasstView erfasst; // eigenes Fenster: der Rand pulsiert in der Deckkraft, die Pille soll ruhig stehen
    private WindowManager erfasstWm;
    private Blase blase;
    private ValueAnimator puls;
    private MediaPlayer player;
    private float[] pegel; // Lautstärke der laufenden Ansage je 40 ms, für die Blase
    private AudioFocusRequest fokus;
    private int alteLautstaerke = -1;
    private boolean endet; // Dienst soll enden, sobald die Ansage fertig ist
    private static final long PAUSE = 15_000, AUGE = 180_000, ENDE = 1_200_000;
    private String zustand;
    private long lebtSeit; // letztes Lebenszeichen (uptime), für das Auge nach „Weiter“ zurück in den Leerlauf
    private boolean vorn; // Dienst ist im Vordergrund: nicht bei jedem Lebenszeichen neu melden, das kostet das System Zeit
    private long pulsBild; // letztes Bild des Pulsierens (uptime)
    private String trennAnsage; // Datei „Getrennt …“, liegt seit agent-adb start bereit (--es trennansage)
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
    private final Runnable zumAuge = () -> { zeige("liest"); if (blase != null) Meldung.hintergrund(this, blase.fid); };
    private final Runnable zumEnde = this::verwaistBeenden;
    private final Runnable wiederZeigen = () -> verstecken(false); // Hülle abgebrochen: nicht für immer weg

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

    private Notification vordergrundMeldung(String z) {
        int titel;
        if ("liest".equals(z)) titel = R.string.status_reading;
        else if ("halt".equals(z)) titel = R.string.status_pause;
        else if ("frage".equals(z)) titel = R.string.status_question;
        else if ("leerlauf".equals(z)) titel = R.string.status_idle;
        else if ("fertig".equals(z)) titel = R.string.status_done;
        else if ("arbeitet".equals(z) || "gleich".equals(z)) titel = R.string.status_working;
        else titel = R.string.edge_active;
        return new Notification.Builder(this, "rand")
                .setSmallIcon(R.drawable.ic_stat_agent)
                .setContentTitle(getString(titel))
                .setContentIntent(Meldung.appOeffnen(this))
                .setOnlyAlertOnce(true)
                .build();
    }

    private int start(Intent intent) {
        // Nach startForegroundService muss startForeground sofort kommen, auch wenn wir gleich wieder enden.
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("rand", getString(R.string.channel_edge), NotificationManager.IMPORTANCE_LOW));
        String z = intent == null ? null : intent.getStringExtra("zustand");
        if (!vorn) {
            if (Build.VERSION.SDK_INT >= 34) startForeground(1, vordergrundMeldung(z), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            else startForeground(1, vordergrundMeldung(z));
        }
        vorn = true;
        Unsichtbar.pruefen(this);

        if (intent != null && intent.hasExtra("imbild")) bleibtImBild = intent.getBooleanExtra("imbild", false);
        Unsichtbar.imBild(this, testlauf || bleibtImBild);
        if (intent != null && intent.hasExtra("verstecken")) verstecken(intent.getBooleanExtra("verstecken", false));
        if (z != null && intent.getBooleanExtra("test", false) && aktuell != null && !testlauf) {
            log("test abgelehnt, ein Agent hat den Rand"); // die App fragt nur jede Sekunde ab, ob ein Agent dran ist
            return START_NOT_STICKY;
        }
        if (z != null && !z.equals("aus") && !intent.getBooleanExtra("test", false) && getrennt(this, intent.getStringExtra("fid"))) {
            log("zustand " + z + " kommt zu spät, der Nutzer hat getrennt");
            if (view == null) beenden();
            return START_NOT_STICKY;
        }
        if (z != null) { // neuer Zustand: geplantes Ende gilt nicht mehr. Nur Ansage: Rand und Ende bleiben, wie sie sind
            handler.removeCallbacksAndMessages(null);
            if (versteckt) handler.postDelayed(wiederZeigen, 10_000);
            endet = false;
            testlauf = intent.getBooleanExtra("test", false);
            blasentest = testlauf && intent.getBooleanExtra("blasentest", false);
            Unsichtbar.imBild(this, testlauf || bleibtImBild); // im Test will der Nutzer Screenshots seines Designs
        }
        if (intent != null) ansage(intent.getStringExtra("ansage"));
        if (intent != null && intent.hasExtra("trennansage")) {
            trennAnsage = intent.getStringExtra("trennansage");
            getSharedPreferences("einstellungen", MODE_PRIVATE).edit().putString("trenn_ansage", trennAnsage).apply();
        } else if (trennAnsage == null) {
            trennAnsage = getSharedPreferences("einstellungen", MODE_PRIVATE).getString("trenn_ansage", null);
        }
        if (intent != null && z == null && view != null) {
            // finger und aufnahme schickt der Wächter auf dem Handy, der lebt ohne Agent weiter
            if (!intent.hasExtra("finger") && !intent.hasExtra("aufnahme")) lebtNoch();
            if (intent.hasExtra("aufnahme")) aufnahme(intent.getBooleanExtra("aufnahme", false));
            if (intent.getBooleanExtra("lebt", false) && !testlauf && zustand != null && zustand.matches("arbeitet|leerlauf")) { // Test zeigt seinen Zustand fest
                if (!zustand.equals("arbeitet")) zeige("arbeitet");
                wach();
            }
            if (intent.getBooleanExtra("blitz", false)) blitz();
            // Die Blase sieht nur den Anfang einer Geste: die adb-Hülle meldet jede Sekunde, solange der Finger noch liegt (Wischen)
            if (intent.getBooleanExtra("finger", false) && !testlauf && blase != null) blase.beruehrt();
            if (intent.getBooleanExtra("will", false) && !testlauf && blase != null) blase.will(); // Agent wartet aufs Loslassen
            return START_NOT_STICKY;
        }
        if (z == null || z.equals("aus") || !Settings.canDrawOverlays(this)) {
            // Auch nach einem Neustart des Prozesses (adb install -r, vom System beendet) mitten im Lauf: dann holt der
            // Countdown der Hülle Rand und Blase zurück, files/zustand sagte ja noch „arbeitet“
            if (z == null) ausSchreiben(); else datei("zustand", "aus");
            if ("aus".equals(z)) leereTrennAnsage();
            randWeg();
            beenden();
            return START_NOT_STICKY;
        }
        // Bedienungshilfe wurde zwischendurch ein- oder ausgeschaltet: detachte Ebene (getParent() == null) sauber neu anlegen
        if (view != null && view.getParent() == null) { view = null; viewWm = null; }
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
            Unsichtbar.fenster(view);
            viewWm = ebene.getSystemService(WindowManager.class);
            viewWm.addView(view, p);
        }
        if (blase != null && !blase.ebeneAktuell()) { blase.zerstoeren(); blase = null; }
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
        if (!z.equals("fertig")) lebtNoch();
        if (intent.getBooleanExtra("blitz", false)) blitz();
        return START_NOT_STICKY;
    }

    /** Screenshot fertig: Blitz über den Rand, Kamera-Kreis und Pille im eigenen Fenster. */
    private void blitz() {
        view.blitz();
        if (erfasst != null && erfasst.laeuft) return; // Screenshot während eines Videos: nur blitzen, die Pille bleibt
        erfasstFenster();
        erfasst.zeige();
    }

    /** Video des Agenten: nur, wo die Pille nicht selbst im Video landet. */
    private void aufnahme(boolean an) {
        boolean halt = "halt".equals(zustand);
        if (!an) { // fertig: blitzen wie nach einem Screenshot
            if (erfasst == null || !erfasst.laeuft) return;
            if (halt) { erfasst.abbruch(); return; }
            view.blitz();
            erfasst.aufnahmeEnde();
            return;
        }
        if (halt || !Unsichtbar.wirkt() || erfasst != null && erfasst.laeuft) return;
        erfasstFenster();
        erfasst.aufnahme();
    }

    private void erfasstFenster() {
        if (erfasst != null && erfasst.getParent() == null) { erfasst = null; erfasstWm = null; } // Bedienungshilfe aus: System hat das Fenster entfernt
        if (erfasst == null) {
            erfasst = new ErfasstView(this);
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
            p.setFitInsetsTypes(0);
            Unsichtbar.fenster(erfasst);
            erfasstWm = ebene.getSystemService(WindowManager.class);
            erfasstWm.addView(erfasst, p);
        }
    }

    /** Der Nutzer hat in der Blase getippt. */
    private void vonBlase(String z) {
        if (z.equals("finger")) { // Finger irgendwo auf dem Bildschirm: Pille schnell weg, sonst nichts
            if (erfasst != null) erfasst.weg(false);
            return;
        }
        log("blase meldet " + z);
        if (z.equals("aus")) { // Nutzer hat getrennt: sofort Schluss und sofort sagen, nicht erst, wenn der Agent es merkt
            Toast.makeText(this, getString(R.string.toast_cancelled), Toast.LENGTH_LONG).show();
            if (testlauf) { blase.weg(); return; }
            String abschied = trennAnsage;
            schluss("getrennt");
            Meldung.getrennt(this);
            ansage(abschied);
            beenden();
            return;
        }
        if (z.equals("abgelaufen")) { // Pause zu lang, Agent gestoppt: nur still in die Leiste, kein Ton, kein Toast
            Meldung.abgelaufen(this, (int) (Blase.PAUSE_MAX / 60_000));
            if (testlauf) {
                blase.weg();
                if (blasentest) handler.postDelayed(testWeiter, 3000); // die Seite ist noch offen: Test geht weiter
                return;
            }
            schluss("getrennt");
            beenden();
            return;
        }
        handler.removeCallbacks(zurPause);
        handler.removeCallbacks(zumAuge);
        handler.removeCallbacks(testWeiter); // Tipp im Countdown: Halt bleibt, bis der Nutzer weitermacht
        zeige(z);
        if (testlauf) return; // im Test keine Uhr bis Leerlauf und Auge, der gewählte Zustand bleibt
        if (z.equals("arbeitet")) wach();
        if (z.equals("leerlauf")) handler.postDelayed(zumAuge, Math.max(0, AUGE - (SystemClock.uptimeMillis() - lebtSeit)));
    }

    /** Uhr bis leerlauf und Auge neu starten. */
    private void wach() {
        lebtSeit = SystemClock.uptimeMillis();
        handler.removeCallbacks(zurPause);
        handler.removeCallbacks(zumAuge);
        handler.postDelayed(zurPause, PAUSE);
        handler.postDelayed(zumAuge, AUGE);
    }

    /** agent-adb hat sich gemeldet (Zustand, Lebenszeichen, Ansage, Screenshot): Uhr bis zum Selbst-Ende neu starten.
     *  Tipps des Nutzers zählen nicht, sie halten einen toten Agenten nicht am Leben. */
    private void lebtNoch() {
        if (testlauf) return;
        handler.removeCallbacks(zumEnde);
        handler.postDelayed(zumEnde, ENDE);
    }

    /** 20 min nichts von agent-adb: der Agent kommt nicht mehr (abgestürzt, Kontingent leer, `end` vergessen). Wie `end`, nur
     *  still: Blase und Rand weg, Nicht stören aus, eine Meldung in der Leiste. Den Bildschirm-Timeout stellt der Wächter zurück. */
    private void verwaistBeenden() {
        log("verwaist: " + ENDE / 60_000 + " min ohne agent-adb, Lauf beendet");
        Meldung.beendet(this, (int) (ENDE / 60_000));
        schluss("beendet");
        beenden();
    }

    private void leereTrennAnsage() {
        trennAnsage = null;
        getSharedPreferences("einstellungen", MODE_PRIVATE).edit().remove("trenn_ansage").apply();
    }

    /** Lauf vorbei, ohne dass agent-adb es sagt: Blase, Rand und Nicht stören weg. warum steht in files/zustand, bis der nächste
     *  Lauf beginnt: „getrennt“ (Nutzer, Pause abgelaufen) oder „beendet“ (Agent weg). */
    private void schluss(String warum) {
        handler.removeCallbacksAndMessages(null); // keine Uhr mehr, die einen Zustand ohne Rand zeigen will
        Ruhe.setze(this, false);
        leereTrennAnsage();
        datei("zustand", warum);
        if (erfasst != null && erfasst.getVisibility() == View.VISIBLE && (erfasst.laeuft || erfasst.abbruch)) {
            // „Aufnahme abgebrochen“ noch zeigen, auch wenn der Dienst schon endet
            ErfasstView e = erfasst;
            WindowManager wm = erfasstWm != null ? erfasstWm : getSystemService(WindowManager.class);
            erfasst = null;
            erfasstWm = null;
            e.hoch = warum.equals("getrennt"); // darunter steht die Systemmeldung „Getrennt“
            e.abbruch();
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                if (e.getParent() != null) try { wm.removeView(e); } catch (IllegalArgumentException ignored) { }
            }, 4000);
        }
        randWeg();
    }

    /** files/zustand „aus“, außer der Lauf ist schon mit Grund zu Ende (schluss). */
    private void ausSchreiben() {
        if (!lies(this, "zustand").matches("beendet|getrennt")) datei("zustand", "aus");
    }

    /** Hat der Nutzer den Lauf mit dieser Frage-ID getrennt? Jeder Lauf hat eine neue. */
    static boolean getrennt(Context c, String fid) { return fid != null && lies(c, "antwort").equals(fid + ":stop"); }

    private static String lies(Context c, String name) {
        try {
            return new String(java.nio.file.Files.readAllBytes(new File(c.getExternalFilesDir(null), name).toPath()), java.nio.charset.StandardCharsets.UTF_8).trim();
        } catch (Exception e) { // fehlt, oder Speicher nicht bereit
            return "";
        }
    }

    private void zeige(String z) {
        // Pause: der Wächter stoppt die Aufnahme, hier gleich sagen
        if (z.equals("halt") && erfasst != null && erfasst.laeuft) erfasst.abbruch();
        boolean wieder = z.equals(zustand) && z.matches("halt|frage"); // agent-adb schickt halt wiederholt: nicht neu blinken
        boolean geaendert = !z.equals(zustand);
        if (geaendert) log("zustand " + zustand + " -> " + z);
        zustand = aktuell = z;
        if (geaendert && vorn) getSystemService(NotificationManager.class).notify(1, vordergrundMeldung(z));
        if (!testlauf) datei("zustand", z);
        if (!testlauf) Ruhe.zustand(this, z); // Banner landen still in der Leiste, solange der Agent tippt
        long dauer = 2000;
        if (z.equals("gleich")) dauer = 300;
        if (z.equals("frage")) dauer = 800;
        if (z.equals("fertig")) { // im Test geht es danach weiter, die Seite zum Einstellen ist ja noch offen
            if (!testlauf) leereTrennAnsage();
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
            // (Passwort-Manager) jeden Tipp: Frage dreimal aufblinken, Halt einmal kurz aufleuchten (den hat der Nutzer selbst
            // ausgelöst und will jetzt ans Gerät), dann weg, die Blase zeigt den Zustand weiter
            if (z.equals("halt")) puls = ValueAnimator.ofFloat(view.getAlpha(), 1f, 0f).setDuration(1000);
            else {
                puls = ValueAnimator.ofFloat(1f, 0f);
                puls.setDuration(300);
                puls.setRepeatMode(ValueAnimator.REVERSE);
                puls.setRepeatCount(4); // 1→0→1→0→1→0
                puls.setCurrentFraction(1f - view.getAlpha()); // von der aktuellen Deckkraft aus, kein Sprung
            }
            puls.addUpdateListener(a -> view.setAlpha((float) a.getAnimatedValue()));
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
            puls.addUpdateListener(a -> { // 30 Bilder/s wie der Rand selbst: jedes Bild setzt den ganzen Bildschirm neu zusammen
                long t = SystemClock.uptimeMillis();
                if (t - pulsBild < 30) return;
                pulsBild = t;
                view.setAlpha((float) a.getAnimatedValue());
            });
            puls.setCurrentFraction(Math.max(0f, Math.min(1f, (1f - view.getAlpha()) / 0.65f))); // ohne Sprung weiter
            puls.start();
        }
    }

    /** Screenshot der adb-Hülle: Blase und Rand fehlen im Bild. Nach zwei Bildern ist der Bildschirm ohne sie gezeichnet. */
    private boolean versteckt;
    private static boolean bleibtImBild; // --ez imbild

    private void verstecken(boolean an) {
        if (an && Unsichtbar.wirkt()) { datei("versteckt", "1"); return; } // stehen in keiner Aufnahme
        versteckt = an;
        handler.removeCallbacks(wiederZeigen);
        if (view != null) view.versteckt(an);
        if (blase != null) blase.versteckt(an);
        if (an && erfasst != null) erfasst.weg(true); // nächster Screenshot innerhalb der Anzeigezeit: Pille nicht im Bild
        if (!an) return;
        handler.postDelayed(wiederZeigen, 10_000);
        Choreographer ch = Choreographer.getInstance();
        ch.postFrameCallback(t -> ch.postFrameCallback(t2 -> datei("versteckt", "1")));
    }

    /** files/<name> für agent-adb: erst .tmp, dann umbenennen, die Hülle liest nie halbe Dateien. */
    private void datei(String name, String inhalt) {
        File dir = getExternalFilesDir(null);
        if (dir == null) return;
        File tmp = new File(dir, name + ".tmp");
        try (java.io.FileOutputStream o = new java.io.FileOutputStream(tmp)) {
            o.write(inhalt.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (java.io.IOException e) {
            tmp.delete();
            return;
        }
        if (!tmp.renameTo(new File(dir, name))) tmp.delete();
    }

    /** Als Medienton: kommt bei „Nicht stören“ durch und bei Kopfhörern nur dort, Musik wird nur leiser. */
    private void ansage(String name) {
        SharedPreferences ein = getSharedPreferences("einstellungen", MODE_PRIVATE);
        if (name == null || !ein.getBoolean("stimme", true)) return;
        File f = new File(getExternalFilesDir(null), new File(name).getName());
        if (!f.exists()) return;
        stopAnsage();
        AudioManager am = getSystemService(AudioManager.class);
        // Während eines Anrufs (der Agent darf dann weiterarbeiten) bleibt er still, das Mikrofon hörte sonst mit
        if (am.getMode() != AudioManager.MODE_NORMAL) { log("ansage im anruf ausgelassen"); return; }
        if (!ein.getBoolean("lautstaerke_handy", true)) {
            try {
                alteLautstaerke = am.getStreamVolume(AudioManager.STREAM_MUSIC);
                int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(max * Math.min(ein.getInt("lautstaerke", 80), 100) / 100f), 0);
            } catch (RuntimeException e) {
                log("lautstaerke setzen fehlgeschlagen: " + e);
                alteLautstaerke = -1;
            }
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
            player.setOnErrorListener((m, what, extra) -> {
                log("ansage fehler what=" + what + " extra=" + extra);
                stopAnsage();
                if (endet) stopSelf();
                return true;
            });
            long t0 = SystemClock.uptimeMillis();
            pegel = f.length() <= 4L * 1024 * 1024 ? pegel(f) : null;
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
        if (m != null && m.isPlaying() && pegel != null) blase.spricht(pegel, () -> {
            try { return player == null ? Integer.MAX_VALUE : player.getCurrentPosition(); }
            catch (IllegalStateException e) { return Integer.MAX_VALUE; }
        });
        else blase.spricht(null, null);
    }

    /** Lautstärke je 40 ms aus einer WAV mit 16 bit (Piper), 0..1 relativ zur lautesten Stelle. null: anderes Format. */
    static float[] pegel(File f) {
        try {
            return pegel(java.nio.file.Files.readAllBytes(f.toPath()));
        } catch (Exception e) {
            return null;
        }
    }

    static float[] pegel(byte[] daten) {
        try {
            if (daten == null || daten.length < 44) return null;
            java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(daten).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            if (b.getInt(0) != 0x46464952) return null; // "RIFF"
            int kanaele = 0, rate = 0, bits = 0, i = 12;
            while (i >= 12 && i + 8 <= b.limit()) {
                int id = b.getInt(i), len = b.getInt(i + 4);
                if (len < 0) return null; // sonst Endlosschleife bei kaputtem Chunk-Header
                if (id == 0x20746d66 && len >= 16 && i + 8L + len <= b.limit()) { // "fmt "
                    kanaele = b.getShort(i + 10); rate = b.getInt(i + 12); bits = b.getShort(i + 22);
                }
                if (id == 0x61746164 && bits == 16 && kanaele > 0 && rate >= 25) { // "data"
                    long rohFenster = (long) rate * kanaele * 40 / 1000;
                    int proFenster = (int) Math.min(Integer.MAX_VALUE, Math.max(1L, rohFenster));
                    int verfuegbar = Math.min(len, b.limit() - i - 8) / 2;
                    if (verfuegbar <= 0) return null;
                    int anzahl = Math.max(1, (verfuegbar + proFenster - 1) / proFenster);
                    float[] p = new float[anzahl];
                    float max = 1;
                    for (int k = 0; k < p.length; k++) {
                        int start = k * proFenster;
                        int ende = Math.min(verfuegbar, start + proFenster);
                        double summe = 0;
                        for (int j = start; j < ende; j++) { double v = b.getShort(i + 8 + 2 * j); summe += v * v; }
                        p[k] = (float) Math.sqrt(summe / Math.max(1, ende - start));
                        max = Math.max(max, p[k]);
                    }
                    for (int k = 0; k < p.length; k++) p[k] /= max;
                    return p;
                }
                long weiter = i + 8L + len + (len & 1);
                if (weiter > b.limit() || weiter <= i) break;
                i = (int) weiter;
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
        if (alteLautstaerke >= 0) {
            try { am.setStreamVolume(AudioManager.STREAM_MUSIC, alteLautstaerke, 0); }
            catch (RuntimeException ignored) { }
        }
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
        if (blase != null) { blase.zerstoeren(); blase = null; }
        if (view != null) {
            RandView v = view;
            WindowManager wm = viewWm != null ? viewWm : getSystemService(WindowManager.class);
            Runnable weg = () -> {
                if (v.getParent() != null) {
                    try { wm.removeView(v); } catch (IllegalArgumentException ignored) { }
                }
            };
            if (v.getVisibility() != View.VISIBLE) weg.run();
            else { // schrumpft zur Kante, auch wenn der Dienst schon endet
                v.verschwindet(weg);
                new Handler(Looper.getMainLooper()).postDelayed(weg, 1000); // falls kein Bild mehr kommt (Bildschirm aus)
            }
        }
        view = null;
        viewWm = null;
        if (erfasst != null) {
            ErfasstView e = erfasst;
            WindowManager wm = erfasstWm != null ? erfasstWm : getSystemService(WindowManager.class);
            if (e.getParent() != null) {
                try { wm.removeView(e); } catch (IllegalArgumentException ignored) { }
            }
        }
        erfasst = null;
        erfasstWm = null;
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (blase != null) blase.gedreht();
    }

    @Override
    public void onDestroy() {
        aktuell = null;
        ausSchreiben();
        Ruhe.setze(this, false);
        testlauf = blasentest = false;
        Unsichtbar.imBild(this, bleibtImBild);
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
        private int dickeDp;
        private int wellenProzent;
        private boolean bildGeplant;
        private final Runnable naechstesBild = () -> { bildGeplant = false; invalidate(); };
        private final RectF strichRect = new RectF();
        private final SharedPreferences ein;
        private final SharedPreferences.OnSharedPreferenceChangeListener neu = (e, k) -> { // Feld: Android hält den Hörer nur schwach
            if ("stil".equals(k)) stilWechsel();
            else { werteLaden(); zustand(zustand); }
        };

        RandView(Context c) {
            super(c);
            paint.setStyle(Paint.Style.STROKE);
            ein = c.getSharedPreferences("einstellungen", Context.MODE_PRIVATE);
            stil = ein.getString("stil", "wabern");
            werteLaden();
            if (Build.VERSION.SDK_INT >= 33) try {
                shader = new RuntimeShader(SHADER);
                flaeche.setShader(shader);
            } catch (IllegalArgumentException e) { // Shader kompiliert auf dem Gerät nicht: einfacher Strich statt Absturz
                log("shader " + e.getMessage());
            }
        }

        private void werteLaden() {
            dickeDp = ein.getInt("dicke_" + stil, ein.getInt("dicke", DICKE));
            wellenProzent = ein.getInt("wellen_" + stil, ein.getInt("wellen", WELLEN));
        }

        @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); ein.registerOnSharedPreferenceChangeListener(neu); }
        @Override protected void onDetachedFromWindow() {
            removeCallbacks(naechstesBild);
            bildGeplant = false;
            ein.unregisterOnSharedPreferenceChangeListener(neu);
            super.onDetachedFromWindow();
        }

        @Override
        public WindowInsets onApplyWindowInsets(WindowInsets i) {
            if (Build.VERSION.SDK_INT >= 31) {
                RoundedCorner rc = i.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT);
                ecke = rc == null ? 0 : rc.getRadius();
            } else {
                ecke = 0;
            }
            return super.onApplyWindowInsets(i);
        }

        private void stilWechsel() {
            String s = ein.getString("stil", "wabern");
            if (s.equals(stil) || stilWartet) return;
            if (getVisibility() != VISIBLE || verschwindet()) { stil = s; werteLaden(); invalidate(); return; }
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
            if (stilWartet) { stilWartet = false; stil = ein.getString("stil", "wabern"); werteLaden(); }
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

        private boolean versteckt;

        void versteckt(boolean an) { versteckt = an; invalidate(); }

        void blitz() {
            ValueAnimator a = ValueAnimator.ofFloat(0.6f, 0f);
            a.setDuration(350);
            a.addUpdateListener(x -> { blitz = (float) x.getAnimatedValue(); invalidate(); });
            a.start();
        }

        @Override
        protected void onDraw(Canvas c) {
            if (versteckt) return;
            float wachsen = wachsen();
            boolean gpu = shader != null && !"strich".equals(stil) && c.isHardwareAccelerated(); // ohne GPU wirft der Shader (am Tablet gesehen): dann Strich
            float t = farbeSeit == 0 ? 1 : Math.min(1, farbeT());
            boolean welle = gpu && t < 1;
            int alt = farbeAlt;
            int f = farbeJetzt(welle);
            zeichne(c, gpu, f, welle ? alt : f, welle ? t : 1, wachsen);
            if (gpu && !bildGeplant) { bildGeplant = true; postDelayed(naechstesBild, 33); } // 30 Bilder/s, ohne doppelte Timer zu stapeln
            if (blitz > 0) {
                weiss.setColor(((int) (blitz * 255) << 24) | 0xFFFFFF);
                c.drawRect(0, 0, getWidth(), getHeight(), weiss);
            }
        }

        /** Ein Rand in Farbe f; welle < 1: neue Farbe f läuft von der Kante bis zur Front, dahinter noch alt. */
        private void zeichne(Canvas c, boolean gpu, int f, int alt, float welle, float wachsen) {
            float d = dickeDp * dp * wachsen, r = ecke > 0 ? ecke : ECKEN * dp;
            if (gpu && Build.VERSION.SDK_INT >= 33) {
                shader.setFloatUniform("uSize", getWidth(), getHeight());
                shader.setFloatUniform("uRadius", r);
                shader.setFloatUniform("uWidth", Math.max(d * 2.5f, 0.5f)); // 0 teilt im Shader durch null
                // ponytail: Zeit springt einmal pro Stunde zurück (ein Ruck), hält die Zahlen klein genug für float im Shader
                shader.setFloatUniform("uTime", (SystemClock.uptimeMillis() % 3_600_000) / 1000f);
                shader.setFloatUniform("uSpeed", TEMPO);
                float wellen = wellenProzent / 100f;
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
                shader.setFloatUniform("uMix", (dickeDp - 2) / 38f * wellen); // 1 = Sog von früher (Dicke und Spikes voll)
                c.drawRect(0, 0, getWidth(), getHeight(), flaeche);
            } else {
                float inset = (d / 2 + 2 * dp) * wachsen;
                strichRect.set(inset, inset, getWidth() - inset, getHeight() - inset);
                // Schein: zwei breitere, durchsichtige Striche unter dem scharfen Strich, gleich breit bei jeder Dicke
                float[] breite = {d + 16 * dp * wachsen, d + 7 * dp * wachsen, d};
                int[] alpha = {45, 90, 255};
                for (int i = 0; i < 3; i++) {
                    paint.setStrokeWidth(breite[i]);
                    paint.setColor((f & 0x00FFFFFF) | (alpha[i] << 24));
                    c.drawRoundRect(strichRect, r, r, paint);
                }
            }
        }
    }

    /** Nach einem Screenshot: Kamera-Kreis in der Mitte leuchtet mit dem Blitz kurz auf, unten steht die Pille „Bildschirm
     *  erfasst“ mit Häkchen 3 s. Material nach dem Design der Blase: Glas halb durchsichtig mit heller Kante,
     *  Keks und Kreis als volle Fläche; hell oder dunkel wie die Blase. Ein Finger des Nutzers blendet sie schnell aus. */
    static class ErfasstView extends View {
        private static final long KREIS_EIN = 120, KREIS_AUS = 900, PILLE_EIN = 220, STEHT = 3000, PILLE_AUS = 300, WEG = 150;
        private final float dp = getResources().getDisplayMetrics().density;
        private final SharedPreferences ein;
        private final Paint fuell = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strich = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.text.TextPaint schrift = new android.text.TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path pfad = new android.graphics.Path();
        private long seit, wegSeit; // uptime von zeige() und weg(false), 0 = nicht
        private float wegVon = 1; // Deckkraft der Pille, als der Finger kam
        private int unten; // Navigationsleiste in px
        boolean laeuft; // Video läuft: nur die Pille, sie bleibt
        private boolean film; // Zeichen und Text fürs Video statt für den Screenshot, auch noch beim Ausblenden
        private boolean abbruch; // Video durch Pause oder Trennen beendet: rotes Kreuz, kein Kreis
        private boolean hoch; // Pille über der Systemmeldung beim Trennen

        ErfasstView(Context c) {
            super(c);
            ein = c.getSharedPreferences("einstellungen", Context.MODE_PRIVATE);
            strich.setStyle(Paint.Style.STROKE);
            strich.setStrokeCap(Paint.Cap.ROUND);
            strich.setStrokeJoin(Paint.Join.ROUND);
            schrift.setTextSize(16 * getResources().getDisplayMetrics().scaledDensity);
            schrift.setTypeface(android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, 500, false));
            setVisibility(GONE);
        }

        @Override
        public WindowInsets onApplyWindowInsets(WindowInsets i) {
            unten = i.getInsets(WindowInsets.Type.systemBars()).bottom;
            return super.onApplyWindowInsets(i);
        }

        void aufnahme() {
            zeige();
            laeuft = film = true;
        }

        void aufnahmeEnde() {
            zeige(); // Kreis und Pille wie nach einem Screenshot, Zeichen und Text fürs Video
            laeuft = false;
            film = true;
        }

        /** Pause oder Trennen: nur die Pille, ohne Blitz und Kreis. */
        void abbruch() {
            laeuft = false;
            film = abbruch = true;
            seit = SystemClock.uptimeMillis() - PILLE_EIN; // steht schon ganz da
            wegSeit = 0;
            invalidate();
        }

        void zeige() {
            film = abbruch = false;
            seit = SystemClock.uptimeMillis();
            wegSeit = 0;
            setVisibility(VISIBLE);
            invalidate();
        }

        /** sofort: vor dem nächsten Screenshot, ohne Ausblenden. Sonst schnell ausblenden (Finger des Nutzers). */
        void weg(boolean sofort) {
            if (getVisibility() != VISIBLE || laeuft) return;
            if (sofort) { seit = 0; setVisibility(GONE); return; }
            if (wegSeit != 0) return;
            wegVon = pille(SystemClock.uptimeMillis() - seit);
            wegSeit = SystemClock.uptimeMillis();
            invalidate();
        }

        /** Deckkraft der Pille t ms nach zeige(). */
        private static float pille(long t) {
            if (t < PILLE_EIN) return aus(t / (float) PILLE_EIN);
            if (t < STEHT) return 1;
            return Math.max(0, 1 - (t - STEHT) / (float) PILLE_AUS);
        }

        private static float aus(float t) { return 1 - (1 - t) * (1 - t) * (1 - t); } // schneller Start, weiches Auslaufen

        @Override
        protected void onDraw(Canvas c) {
            if (seit == 0) return;
            long jetzt = SystemClock.uptimeMillis(), t = jetzt - seit;
            float a = laeuft ? (t < PILLE_EIN ? aus(t / (float) PILLE_EIN) : 1) : pille(t), k = t < KREIS_EIN ? aus(t / (float) KREIS_EIN) : Math.max(0, 1 - (t - KREIS_EIN) / (float) (KREIS_AUS - KREIS_EIN));
            if (laeuft || abbruch) k = 0; // Kreis erst am Ende, beim Abbruch keiner
            if (wegSeit != 0) {
                float w = Math.max(0, 1 - (jetzt - wegSeit) / (float) WEG);
                a = Math.min(a, wegVon * w);
                k = Math.min(k, w);
            }
            if (a <= 0 && (t > KREIS_AUS || wegSeit != 0 && k <= 0)) { seit = 0; setVisibility(GONE); return; }
            String hell = Aussehen.INSTANCE.hell(ein);
            boolean dunkel = hell.equals("dunkel") || !hell.equals("hell")
                    && (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES;
            boolean glas = Aussehen.INSTANCE.design(ein).equals("glas");
            if (k > 0) kreis(c, k, t < KREIS_EIN ? 0.85f + 0.15f * k : 1);
            if (a > 0) pille(c, a, dunkel, glas);
            if (laeuft && t > PILLE_EIN) postInvalidateDelayed(50); // nur noch der Punkt pulsiert
            else postInvalidateOnAnimation();
        }

        /** Kamera-Kreis in der Mitte, wächst beim Erscheinen leicht. */
        private void kreis(Canvas c, float k, float skala) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f, r = 64 * dp * skala;
            fuell.setShader(new android.graphics.RadialGradient(cx, cy, r * 1.6f, new int[]{argb(0.6f * k, 0xFFFFFF), 0},
                    null, android.graphics.Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, r * 1.6f, fuell); // Schein
            fuell.setShader(null);
            fuell.setColor(argb(0.18f * k, 0)); // dunkle Unterlage: auch auf hellem Hintergrund sichtbar
            c.drawCircle(cx, cy, r, fuell);
            fuell.setColor(argb(0.42f * k, 0xFFFFFF));
            c.drawCircle(cx, cy, r, fuell);
            strich.setStrokeWidth(2 * dp);
            strich.setColor(argb(0.9f * k, 0xFFFFFF));
            c.drawCircle(cx, cy, r, strich);
            fuell.setColor(argb(k, 0xFFFFFF));
            kamera(c, cx, cy, r * 0.9f);
        }

        /** Kamera als Fläche mit ausgesparter Linse, s = Breite. */
        private void kamera(Canvas c, float cx, float cy, float s) {
            if (film) { filmkamera(c, cx, cy, s); return; }
            float h = s * 0.7f, oben = cy - h / 2 + s * 0.08f;
            pfad.reset();
            pfad.setFillType(android.graphics.Path.FillType.EVEN_ODD);
            pfad.addRoundRect(cx - s / 2, oben, cx + s / 2, cy + h / 2, s * 0.14f, s * 0.14f, android.graphics.Path.Direction.CW);
            pfad.addRoundRect(cx - s * 0.2f, oben - s * 0.12f, cx + s * 0.2f, oben + s * 0.05f, s * 0.05f, s * 0.05f, android.graphics.Path.Direction.CW);
            pfad.addCircle(cx, oben + (cy + h / 2 - oben) / 2, s * 0.2f, android.graphics.Path.Direction.CW);
            c.drawPath(pfad, fuell);
        }

        /** Videokamera als Fläche: Gehäuse und Objektiv-Trapez rechts, s = Breite. */
        private void filmkamera(Canvas c, float cx, float cy, float s) {
            pfad.reset();
            pfad.setFillType(android.graphics.Path.FillType.WINDING);
            pfad.addRoundRect(cx - s / 2, cy - s * 0.28f, cx + s * 0.18f, cy + s * 0.28f, s * 0.1f, s * 0.1f, android.graphics.Path.Direction.CW);
            pfad.moveTo(cx + s * 0.22f, cy - s * 0.08f);
            pfad.lineTo(cx + s / 2, cy - s * 0.26f);
            pfad.lineTo(cx + s / 2, cy + s * 0.26f);
            pfad.lineTo(cx + s * 0.22f, cy + s * 0.08f);
            pfad.close();
            c.drawPath(pfad, fuell);
        }

        /** Pille unten über der Navigationsleiste: Kamera, Text, Häkchen in der Farbe für fertig. */
        private void pille(Canvas c, float a, boolean dunkel, boolean glas) {
            String text = getContext().getString(laeuft ? R.string.screen_recording : abbruch ? R.string.screen_record_aborted
                    : film ? R.string.screen_recorded : R.string.screen_captured);
            float h = 52 * dp, rand = 16 * dp, icon = 22 * dp, luecke = 12 * dp, haken = 24 * dp;
            float b = Math.min(getWidth() - 32 * dp, rand + icon + luecke + schrift.measureText(text) + luecke * 2 + haken + rand);
            float y = getHeight() - unten - (hoch ? 104 : 24) * dp - h + (1 - a) * 12 * dp; // gleitet beim Erscheinen leicht hoch
            float x = (getWidth() - b) / 2;
            int grund = dunkel ? 0x1E1F25 : 0xF4F5F7, tinte = dunkel ? 0xFFFFFF : 0x1E1F25;
            fuell.setShadowLayer(12 * dp, 0, 3 * dp, argb(0.25f * a, 0));
            fuell.setColor(argb((glas ? 0.85f : 0.96f) * a, grund)); // Fenster steht auf 0.8, Glas sonst zu dünn über unruhigem Hintergrund
            c.drawRoundRect(x, y, x + b, y + h, h / 2, h / 2, fuell);
            fuell.clearShadowLayer();
            strich.setStrokeWidth(dp);
            if (glas) { // helle Kante oben, wie das Glas der Blase
                strich.setShader(new android.graphics.LinearGradient(0, y, 0, y + h, argb(0.55f * a, 0xFFFFFF), argb(0.08f * a, 0xFFFFFF),
                        android.graphics.Shader.TileMode.CLAMP));
            } else strich.setColor(argb(0.08f * a, tinte));
            c.drawRoundRect(x + dp / 2, y + dp / 2, x + b - dp / 2, y + h - dp / 2, h / 2, h / 2, strich);
            strich.setShader(null);
            float m = y + h / 2;
            fuell.setColor(argb(0.75f * a, tinte));
            kamera(c, x + rand + icon / 2, m, icon);
            schrift.setColor(argb(a, tinte));
            String sichtbar = android.text.TextUtils.ellipsize(text, schrift, b - rand * 2 - icon - haken - luecke * 3, android.text.TextUtils.TruncateAt.END).toString();
            c.drawText(sichtbar, x + rand + icon + luecke, m - (schrift.descent() + schrift.ascent()) / 2, schrift);
            float hx = x + b - rand - haken / 2;
            if (laeuft) { // roter Aufnahmepunkt, pulsiert
                float puls = 0.5f + 0.5f * (float) Math.cos((SystemClock.uptimeMillis() % 1600) / 1600.0 * 2 * Math.PI);
                fuell.setColor(argb(a * (0.35f + 0.65f * puls), 0xE5484D));
                c.drawCircle(hx, m, haken * 0.32f, fuell);
                return;
            }
            fuell.setColor(argb(a, abbruch ? 0xE5484D : Aussehen.farbe(ein, "fertig") & 0xFFFFFF));
            c.drawCircle(hx, m, haken / 2, fuell);
            strich.setStrokeWidth(2.2f * dp);
            strich.setColor(argb(a, 0xFFFFFF));
            if (abbruch) {
                float k = haken * 0.17f;
                c.drawLine(hx - k, m - k, hx + k, m + k, strich);
                c.drawLine(hx - k, m + k, hx + k, m - k, strich);
                return;
            }
            pfad.reset();
            pfad.setFillType(android.graphics.Path.FillType.WINDING);
            pfad.moveTo(hx - haken * 0.22f, m + haken * 0.01f);
            pfad.lineTo(hx - haken * 0.05f, m + haken * 0.17f);
            pfad.lineTo(hx + haken * 0.24f, m - haken * 0.15f);
            c.drawPath(pfad, strich);
        }

        private static int argb(float a, int rgb) { return (Math.round(Math.max(0, Math.min(1, a)) * 255) << 24) | (rgb & 0xFFFFFF); }
    }
}
