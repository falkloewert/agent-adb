package io.github.falkloewert.agentadb;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.SystemClock;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import java.util.function.Consumer;

/** Optionale Bedienungshilfe: liefert auf Anfrage (Bedienung.java) den Elementbaum aller Fenster im Schema von
 *  `uiautomator dump` und spielt Gesten mit Wegpunkten und Haltezeiten ab. Selektoren gleicht nur agent-adb ab, hier gibt es
 *  keine Logik und keine Ereignisverarbeitung. Eigene Fenster (Blase, Rand, Karte) fehlen im Baum.
 *  Eigene Gesten kommen mit Geräte-ID -1 wie `input` (Pixel, Android 17): Blase und Hülle zählen sie nicht als Nutzer.
 *  ponytail: kein Zeitfenster „eigene Geste“, es würde echte Tipps verschlucken; nachrüsten nur, wenn ein Gerät eine andere ID meldet
 *  (dann kommt Exit 6, sicher, aber lästig). */
public class Bedienhilfe extends AccessibilityService {
    static volatile Bedienhilfe da; // null: nicht freigegeben oder (noch) nicht verbunden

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
        s.append("<?xml version='1.0' encoding='UTF-8' standalone='yes' ?><hierarchy rotation=\"").append(d.getRotation()).append("\">");
        int n = 0, ohne = 0;
        for (AccessibilityWindowInfo w : getWindows()) {
            AccessibilityNodeInfo r = w.getRoot();
            if (r == null) { if (w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION) ohne++; continue; }
            if (!getPackageName().contentEquals(String.valueOf(r.getPackageName()))) { knoten(s, r, 0); n++; }
        }
        s.append("</hierarchy>");
        RandDienst.log("baum fenster=" + n + " ohne=" + ohne + " zeichen=" + s.length() + " dauer=" + (SystemClock.uptimeMillis() - t0) + "ms");
        // App-Fenster ohne Knoten: Android 14+ zeigt datensensible Seiten (WLAN, Passwörter) nur Bedienungshilfe-Werkzeugen
        return ohne > 0 ? "" : n > 0 ? s.toString() : null;
    }

    private void knoten(StringBuilder s, AccessibilityNodeInfo k, int index) {
        if (!k.isVisibleToUser()) return;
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
            if (c != null) knoten(s, c, i);
        }
        s.append("</node>");
    }

    private static void ja(StringBuilder s, String name, boolean v) { if (v) s.append(' ').append(name).append("=\"true\""); }

    private static void attr(StringBuilder s, String name, CharSequence v) {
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
                default -> { if (c >= 0x20 || c == '\t') s.append(c); }
            }
        }
        s.append('"');
    }

    /** Geste aus Wegpunkten „x,y,ms;x,y,ms;…“: am ersten Punkt aufsetzen und ms halten, dann in ms zum nächsten (gleicher Punkt:
     *  dort halten), am letzten loslassen. Ein Punkt ist ein Tipp oder langer Druck. fertig bekommt null oder den Fehler. */
    void geste(String punkte, Consumer<String> fertig) {
        float[][] p;
        try {
            String[] t = punkte.split(";");
            p = new float[t.length][];
            long summe = 0;
            for (int i = 0; i < t.length; i++) {
                String[] z = t[i].split(",");
                p[i] = new float[]{Float.parseFloat(z[0]), Float.parseFloat(z[1]), Math.max(1, Long.parseLong(z[2].trim()))};
                summe += (long) p[i][2];
                if (p[i][0] < 0 || p[i][1] < 0) throw new IllegalArgumentException("negativ");
            }
            if (summe > 30_000) throw new IllegalArgumentException("länger als 30 s");
        } catch (RuntimeException e) {
            fertig.accept("punkte: " + e.getMessage());
            return;
        }
        strich(p, 0, null, SystemClock.uptimeMillis(), fertig);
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
                if (weiter) { strich(p, i + 1, s, t0, fertig); return; }
                RandDienst.log("geste punkte=" + p.length + " dauer=" + (SystemClock.uptimeMillis() - t0) + "ms");
                fertig.accept(null);
            }
            @Override public void onCancelled(GestureDescription g) {
                RandDienst.log("geste abgebrochen bei punkt " + i);
                fertig.accept("abgebrochen bei Punkt " + i); // z. B. echter Finger auf dem Bildschirm
            }
        }, null);
        if (!los) fertig.accept("nicht angenommen");
    }
}
