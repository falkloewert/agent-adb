package io.github.falkloewert.agentadb;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.PersistableBundle;
import android.os.SystemClock;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import java.util.function.Consumer;

/** Optionale Bedienungshilfe: liefert auf Anfrage (Bedienung.java) den Elementbaum aller Fenster im Schema von
 *  `uiautomator dump`, spielt Gesten mit Wegpunkten und Haltezeiten ab und schreibt Text in Felder, ohne Tastatur. Selektoren gleicht nur agent-adb ab, hier gibt es
 *  keine Logik und keine Ereignisverarbeitung. Eigene Fenster (Blase, Rand, Karte) fehlen im Baum.
 *  Eigene Gesten kommen mit Geräte-ID -1 wie `input` (Pixel, Android 17): Blase und Hülle zählen sie nicht als Nutzer.
 *  ponytail: kein Zeitfenster „eigene Geste“, es würde echte Tipps verschlucken; nachrüsten nur, wenn ein Gerät eine andere ID meldet
 *  (dann kommt Exit 6, sicher, aber lästig). */
public class Bedienhilfe extends AccessibilityService {
    static volatile Bedienhilfe da; // null: nicht freigegeben oder (noch) nicht verbunden
    static final int MAX_TIEFE = 80;
    /** Binder-Puffer pro Prozess ist 1 MB (UTF-16 = 2 Byte/Zeichen): darüber abbrechen und auf uiautomator ausweichen. */
    static final int MAX_XML_ZEICHEN = 350_000;
    /** BroadcastReceiver-ANR-Grenze liegt bei 10 s: Gesten sicher darunter begrenzen. */
    static final long MAX_GESTE_MS = 9_000;
    private static final String CLIP_LABEL = "agent-adb";

    /** Fenster für Rand und Blase: mit Bedienungshilfe über deren WindowManager als Bedienungshilfe-Overlay, das Android auch
     *  über Seiten zeigt, die fremde Overlays ausblenden (Einstellungen, Paketinstaller, HIDE_NON_SYSTEM_OVERLAY_WINDOWS);
     *  ohne wie bisher als App-Overlay. Gilt für ein Fenster ab dem Anlegen, ein Wechsel mitten im Lauf kommt beim nächsten an. */
    static android.content.Context ebene(android.content.Context c) { Bedienhilfe b = da; return b != null ? b : c; }
    static int typ(android.content.Context ebene) {
        return ebene instanceof Bedienhilfe ? android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                : android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
    }

    @Override protected void onServiceConnected() { da = this; RandDienst.log("bedienhilfe an"); }
    @Override public boolean onUnbind(android.content.Intent i) { da = null; RandDienst.log("bedienhilfe aus"); return super.onUnbind(i); }
    @Override public void onDestroy() { da = null; super.onDestroy(); }
    @Override public void onAccessibilityEvent(AccessibilityEvent e) { }
    @Override public void onInterrupt() { }

    /** Baum als eine Zeile XML, Fenster von oben nach unten; null: kein Fenster lesbar. Schema von uiautomator, nur ohne leere
     *  Attribute und ohne false (enabled steht nur als false da): ein Drittel der Größe, über Tailscale zählt jedes kB. */
    String baum() {
        long t0 = SystemClock.uptimeMillis();
        if (Build.VERSION.SDK_INT >= 34) clearCache(); // sonst könnten Knoten von vor der letzten Änderung kommen
        StringBuilder s = new StringBuilder(64 * 1024);
        Display d = getSystemService(android.hardware.display.DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        int rot = d != null ? d.getRotation() : 0;
        s.append("<?xml version='1.0' encoding='UTF-8' standalone='yes' ?><hierarchy rotation=\"").append(rot).append("\">");
        int n = 0, ohne = 0;
        for (AccessibilityWindowInfo w : getWindows()) {
            AccessibilityNodeInfo r = w.getRoot();
            if (r == null) { if (w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION) ohne++; continue; }
            if (!getPackageName().contentEquals(String.valueOf(r.getPackageName()))) { knoten(s, r, 0, 0); n++; }
        }
        s.append("</hierarchy>");
        RandDienst.log("baum fenster=" + n + " ohne=" + ohne + " zeichen=" + s.length() + " dauer=" + (SystemClock.uptimeMillis() - t0) + "ms");
        // App-Fenster ohne Knoten: Android 14+ zeigt datensensible Seiten (WLAN, Passwörter) nur Bedienungshilfe-Werkzeugen
        return ohne > 0 ? "" : n > 0 ? s.toString() : null;
    }

    private void knoten(StringBuilder s, AccessibilityNodeInfo k, int index, int tiefe) {
        if (!k.isVisibleToUser() || tiefe >= MAX_TIEFE || s.length() > MAX_XML_ZEICHEN) return;
        Rect b = new Rect();
        k.getBoundsInScreen(b);
        s.append("<node index=\"").append(index).append('"');
        attr(s, "text", k.getText());
        attr(s, "resource-id", k.getViewIdResourceName());
        attr(s, "class", k.getClassName());
        attr(s, "package", k.getPackageName());
        attr(s, "content-desc", k.getContentDescription());
        ja(s, "checkable", k.isCheckable()); ja(s, "checked", k.isChecked()); ja(s, "clickable", k.isClickable());
        ja(s, "focusable", k.isFocusable()); ja(s, "focused", k.isFocused()); ja(s, "scrollable", k.isScrollable());
        ja(s, "long-clickable", k.isLongClickable()); ja(s, "password", k.isPassword()); ja(s, "selected", k.isSelected());
        if (!k.isEnabled()) s.append(" enabled=\"false\"");
        s.append(" bounds=\"[").append(b.left).append(',').append(b.top).append("][").append(b.right).append(',').append(b.bottom).append("]\">");
        for (int i = 0; i < k.getChildCount(); i++) {
            // Ab Android 13 holt ein Aufruf den ganzen Teilbaum, sonst je Knoten ein Weg zur App
            AccessibilityNodeInfo c = Build.VERSION.SDK_INT >= 33
                    ? k.getChild(i, AccessibilityNodeInfo.FLAG_PREFETCH_DESCENDANTS_HYBRID) : k.getChild(i);
            if (c != null) knoten(s, c, i, tiefe + 1);
        }
        s.append("</node>");
    }

    private static void ja(StringBuilder s, String name, boolean v) { if (v) s.append(' ').append(name).append("=\"true\""); }

    static void attr(StringBuilder s, String name, CharSequence v) {
        if (v == null || v.length() == 0) return;
        s.append(' ').append(name).append("=\"");
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            switch (c) {
                case '&' -> s.append("&amp;");
                case '<' -> s.append("&lt;");
                case '>' -> s.append("&gt;");
                case '"' -> s.append("&quot;");
                case '\n' -> s.append("&#10;");
                case '\r' -> s.append("&#13;");
                default -> {
                    if (c == 0xFFFE || c == 0xFFFF) {
                        s.append('\uFFFD');
                    } else if (Character.isHighSurrogate(c)) {
                        if (i + 1 < v.length() && Character.isLowSurrogate(v.charAt(i + 1))) {
                            s.append(c).append(v.charAt(++i));
                        } else {
                            s.append('\uFFFD');
                        }
                    } else if (Character.isLowSurrogate(c)) {
                        s.append('\uFFFD');
                    } else if (c >= 0x20 || c == '\t') {
                        s.append(c);
                    }
                }
            }
        }
        s.append('"');
    }

    static float[][] parsePunkte(String punkte) {
        if (punkte == null || punkte.isEmpty()) throw new IllegalArgumentException("leer");
        String[] t = punkte.split(";");
        if (t.length == 0) throw new IllegalArgumentException("leer");
        float[][] p = new float[t.length][];
        long summe = 0;
        for (int i = 0; i < t.length; i++) {
            String[] z = t[i].split(",");
            if (z.length != 3) throw new IllegalArgumentException("erwartet x,y,ms");
            float x = Float.parseFloat(z[0].trim());
            float y = Float.parseFloat(z[1].trim());
            long ms = Math.max(1, Long.parseLong(z[2].trim()));
            if (!Float.isFinite(x) || !Float.isFinite(y) || x < 0 || y < 0)
                throw new IllegalArgumentException("ungültige Koordinate");
            if (ms > MAX_GESTE_MS || summe > MAX_GESTE_MS - ms)
                throw new IllegalArgumentException("länger als " + (MAX_GESTE_MS / 1000) + " s");
            summe += ms;
            p[i] = new float[]{x, y, ms};
        }
        return p;
    }

    /** Geste aus Wegpunkten „x,y,ms;x,y,ms;…“: am ersten Punkt aufsetzen und ms halten, dann in ms zum nächsten (gleicher Punkt:
     *  dort halten), am letzten loslassen. Ein Punkt ist ein Tipp oder langer Druck. fertig bekommt null oder den Fehler. */
    void geste(String punkte, Consumer<String> fertig) {
        float[][] p;
        try {
            p = parsePunkte(punkte);
        } catch (RuntimeException e) {
            fertig.accept("punkte: " + e.getMessage());
            return;
        }
        strich(p, 0, null, SystemClock.uptimeMillis(), fertig);
    }

    /** Text in ein Feld, ohne Tastatur: keine Autokorrektur, kein Leerzeichen nach dem Punkt, Umlaute gehen. Ersetzt den Inhalt.
     *  rahmen „l,t,r,b“ aus dem Baum (agent-adb ui hat den Selektor schon aufgelöst), leer: das Feld mit dem Eingabefokus.
     *  weg setzen: ACTION_SET_TEXT. einfuegen: über die Zwischenablage (als sensibel markiert, Gboard zeigt sie nicht im
     *  Verlauf, danach wieder geleert) und ACTION_PASTE, für Felder, die gesetzten Text nicht übernehmen (manche Web-Seiten);
     *  überschreibt die Zwischenablage des Nutzers. Danach liest sie das Feld nach, auch wenn es gerade nicht im Bild ist
     *  (unter der Tastatur). fertig bekommt ok (Feld zeigt den Text), passwort (nicht prüfbar), „anders:<was das Feld zeigt>“
     *  oder „!abgelehnt“; findet es kein Feld, eine Exception mit Kennung (ohne-fokus, nicht-da, kein-feld; agent-adb ui
     *  übersetzt sie). Der Text kommt nie ins Protokoll. */
    void text(String rahmen, String weg, String text, Consumer<String> fertig) {
        AccessibilityNodeInfo k = rahmen.isEmpty() ? findFocus(AccessibilityNodeInfo.FOCUS_INPUT) : bei(rahmen);
        if (k == null) throw new IllegalStateException(rahmen.isEmpty() ? "ohne-fokus" : "nicht-da");
        if (!k.isEditable()) k = feldDarin(k); // Selektor traf den Rahmen um das Feld (Compose, Material)
        if (k == null) throw new IllegalStateException("kein-feld");
        AccessibilityNodeInfo feld = k;
        // Warten nur per Handler, nie sleep: der Hauptthread zeichnet auch die eigene Karte (gleicher Prozess)
        android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        if (weg.equals("einfuegen")) {
            ClipboardManager cm = getSystemService(ClipboardManager.class);
            ClipData clip = ClipData.newPlainText(CLIP_LABEL, text);
            if (Build.VERSION.SDK_INT >= 33) {
                PersistableBundle e = new PersistableBundle();
                e.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true);
                clip.getDescription().setExtras(e);
            }
            cm.setPrimaryClip(clip);
            Consumer<String> abschluss = res -> {
                leereClip(cm);
                fertig.accept(res);
            };
            boolean hatFokus = feld.isFocused();
            if (!hatFokus) feld.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
            h.postDelayed(() -> { // Web-Seiten übernehmen Fokus und Markierung erst einen Moment später
                try {
                    feld.refresh();
                    Bundle alles = new Bundle(); // alles markieren: Einfügen ersetzt dann wie setzen
                    alles.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0);
                    alles.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, feld.getText() == null ? 0 : feld.getText().length());
                    feld.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, alles);
                    h.postDelayed(() -> {
                        try {
                            if (feld.performAction(AccessibilityNodeInfo.ACTION_PASTE)) pruefe(h, feld, weg, text, 0, abschluss);
                            else abgelehnt(weg, abschluss);
                        } catch (Throwable t) {
                            abschluss.accept("!" + t);
                        }
                    }, 100);
                } catch (Throwable t) {
                    abschluss.accept("!" + t);
                }
            }, hatFokus ? 0 : 150);
            return;
        }
        Bundle b = new Bundle();
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        if (feld.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)) pruefe(h, feld, weg, text, 0, fertig);
        else abgelehnt(weg, fertig);
    }

    /** Löscht nach dem Einfügen unsere eigene Zwischenablage wieder, damit keine Passwörter/Tokens liegen bleiben.
     *  Android 10+ liefert getPrimaryClip() im Hintergrund als null (Fokus fehlt), clearPrimaryClip() funktioniert aber trotzdem. */
    private static void leereClip(ClipboardManager cm) {
        try {
            ClipData aktuell = cm.getPrimaryClip();
            CharSequence label = aktuell != null && aktuell.getDescription() != null ? aktuell.getDescription().getLabel() : null;
            if (aktuell == null || CLIP_LABEL.equals(label)) {
                cm.clearPrimaryClip();
            }
        } catch (Throwable ignored) { }
    }

    private static void abgelehnt(String weg, Consumer<String> fertig) {
        RandDienst.log("text weg=" + weg + " abgelehnt");
        fertig.accept("!abgelehnt");
    }

    /** Steht der Text im Feld? Bis zu dreimal im Abstand von 150 ms (Web-Seiten und Compose übernehmen ihn etwas später). */
    private static void pruefe(android.os.Handler h, AccessibilityNodeInfo feld, String weg, String text, int versuch, Consumer<String> fertig) {
        try {
            feld.refresh();
            if (feld.isPassword()) { fertig.accept("passwort"); return; } // zeigt Punkte, nachprüfen geht nicht
            String steht = feld.getText() == null ? "" : feld.getText().toString();
            if (!steht.equals(text) && versuch < 2) { h.postDelayed(() -> pruefe(h, feld, weg, text, versuch + 1, fertig), 150); return; }
            RandDienst.log("text weg=" + weg + " stimmt=" + steht.equals(text) + " zeichen=" + text.length());
            fertig.accept(steht.equals(text) ? "ok" : "anders:" + steht);
        } catch (Throwable t) {
            fertig.accept("!" + t);
        }
    }

    /** Knoten mit genau diesem Rahmen in irgendeinem Fremdfenster, sichtbares Eingabefeld zuerst. */
    private AccessibilityNodeInfo bei(String rahmen) {
        String[] z = rahmen.split(",");
        if (z.length != 4) throw new IllegalArgumentException("rahmen: " + rahmen);
        Rect soll = new Rect(Integer.parseInt(z[0].trim()), Integer.parseInt(z[1].trim()),
                Integer.parseInt(z[2].trim()), Integer.parseInt(z[3].trim()));
        AccessibilityNodeInfo sichtbar = null, verstecktEdit = null, versteckt = null;
        for (AccessibilityWindowInfo w : getWindows()) {
            AccessibilityNodeInfo r = w.getRoot();
            if (r == null || getPackageName().contentEquals(String.valueOf(r.getPackageName()))) continue;
            java.util.ArrayDeque<AccessibilityNodeInfo> offen = new java.util.ArrayDeque<>();
            offen.add(r);
            while (!offen.isEmpty()) {
                AccessibilityNodeInfo k = offen.poll();
                Rect b = new Rect();
                k.getBoundsInScreen(b);
                if (b.equals(soll)) {
                    boolean vis = k.isVisibleToUser();
                    if (vis && k.isEditable()) return k;
                    if (vis && sichtbar == null) sichtbar = k;
                    else if (!vis && k.isEditable() && verstecktEdit == null) verstecktEdit = k;
                    else if (!vis && versteckt == null) versteckt = k;
                }
                if (!b.contains(soll) && !b.isEmpty()) continue; // ein Kind liegt nur selten außerhalb seines Rahmens
                for (int i = 0; i < k.getChildCount(); i++) { AccessibilityNodeInfo c = k.getChild(i); if (c != null) offen.add(c); }
            }
        }
        return sichtbar != null ? sichtbar : verstecktEdit != null ? verstecktEdit : versteckt;
    }

    private static AccessibilityNodeInfo feldDarin(AccessibilityNodeInfo k) {
        AccessibilityNodeInfo sichtbar = feldDarin(k, 0, true);
        return sichtbar != null ? sichtbar : feldDarin(k, 0, false); // auch unter der Tastatur verdecktes Feld finden
    }

    private static AccessibilityNodeInfo feldDarin(AccessibilityNodeInfo k, int tiefe, boolean nurSichtbar) {
        if (tiefe >= MAX_TIEFE) return null;
        for (int i = 0; i < k.getChildCount(); i++) {
            AccessibilityNodeInfo c = k.getChild(i);
            if (c == null) continue;
            if (c.isEditable() && (!nurSichtbar || c.isVisibleToUser())) return c;
            AccessibilityNodeInfo f = feldDarin(c, tiefe + 1, nurSichtbar);
            if (f != null) return f;
        }
        return null;
    }

    private void strich(float[][] p, int i, GestureDescription.StrokeDescription vorher, long t0, Consumer<String> fertig) {
        Path weg = new Path();
        float[] von = i == 0 ? p[0] : p[i - 1];
        weg.moveTo(von[0], von[1]);
        if (i > 0 && (von[0] != p[i][0] || von[1] != p[i][1])) weg.lineTo(p[i][0], p[i][1]);
        boolean weiter = i < p.length - 1;
        GestureDescription.StrokeDescription s = vorher == null
                ? new GestureDescription.StrokeDescription(weg, 0, (long) p[i][2], weiter)
                : vorher.continueStroke(weg, 0, (long) p[i][2], weiter);
        boolean los = dispatchGesture(new GestureDescription.Builder().addStroke(s).build(), new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription g) {
                try {
                    if (weiter) { strich(p, i + 1, s, t0, fertig); return; }
                    RandDienst.log("geste punkte=" + p.length + " dauer=" + (SystemClock.uptimeMillis() - t0) + "ms");
                    fertig.accept(null);
                } catch (Throwable t) {
                    fertig.accept(String.valueOf(t));
                }
            }
            @Override public void onCancelled(GestureDescription g) {
                RandDienst.log("geste abgebrochen bei punkt " + i);
                fertig.accept("abgebrochen bei Punkt " + i); // z. B. echter Finger auf dem Bildschirm
            }
        }, null);
        if (!los) fertig.accept("nicht angenommen");
    }
}
