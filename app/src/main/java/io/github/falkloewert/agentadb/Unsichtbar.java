package io.github.falkloewert.agentadb;

import android.content.Context;
import android.os.Build;
import android.view.AttachedSurfaceControl;
import android.view.SurfaceControl;
import android.view.View;
import android.view.ViewTreeObserver;
import java.io.File;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.WeakHashMap;
import org.lsposed.hiddenapibypass.HiddenApiBypass;

/** Blase, Rand und Pille stehen auf dem Display, fehlen aber in Screenshots und Bildschirmvideos:
 *  SurfaceControl.Transaction.setSkipScreenshot, eine versteckte Schnittstelle (darum HiddenApiBypass). Klappt es, legt die App
 *  files/unsichtbar an und die adb-Hülle blendet nichts mehr aus. Klappt es nicht (vor Android 13, Schnittstelle geändert),
 *  bleibt alles wie früher: ausblenden, Screenshot, einblenden.
 *  Ausnahme ist die aufgeklappte Frage: sie bleibt absichtlich in der Aufnahme, Pause- und Auge-Karte fehlen.
 *  ponytail: „klappt“ heißt, der Aufruf ging ohne Fehler durch, nachsehen kann die App nicht; ignoriert ein Gerät ihn still,
 *  braucht es eine Sperrliste. */
final class Unsichtbar {
    /** Fenster, das manchmal absichtlich in der Aufnahme steht. Die Ansicht sagt es selbst, bei jedem Bild neu. */
    interface Ausnahme { boolean inAufnahme(); }

    private static final class Stand {
        WeakReference<SurfaceControl> sc = new WeakReference<>(null);
        boolean imBild;
    }

    private static final Map<View, Stand> FENSTER = new WeakHashMap<>();
    private static final Method WURZEL, SETZEN; // null: geht auf diesem Gerät nicht
    private static boolean wirkt;
    private static boolean imBild; // Fenster sollen in der Aufnahme stehen (Test der Seite Aussehen, --ez imbild)
    private static Boolean markeAufPlatte; // letzter geschriebener Stand von files/unsichtbar (spart FUSE-I/O pro Frame)

    static {
        Method w = null, s = null;
        if (Build.VERSION.SDK_INT >= 33) try {
            w = HiddenApiBypass.getDeclaredMethod(Class.forName("android.view.ViewRootImpl"), "getSurfaceControl");
            s = HiddenApiBypass.getDeclaredMethod(SurfaceControl.Transaction.class, "setSkipScreenshot", SurfaceControl.class, boolean.class);
        } catch (Throwable e) {
            RandDienst.log("unsichtbar geht nicht: " + e);
            w = s = null;
        }
        WURZEL = w;
        SETZEN = s;
    }

    /** Fehlen die Fenster gerade in Aufnahmen? */
    static boolean wirkt() { return wirkt && !imBild; }

    /** Stellt sicher, dass nach einem OS-Update ohne Unterstützung kein altes files/unsichtbar stehen bleibt. */
    static void pruefen(Context c) {
        if (SETZEN == null) marke(c, false);
    }

    static void imBild(Context c, boolean ja) {
        if (imBild == ja) {
            if (ja) marke(c, false);
            return;
        }
        imBild = ja;
        for (View v : FENSTER.keySet()) {
            if (v.isAttachedToWindow()) {
                setzen(v);
                v.invalidate(); // stellt sicher, dass applyTransactionOnDraw mit dem nächsten Bild committed wird
            }
        }
        // Auch wenn gerade kein Fenster sichtbar zeichnet (z. B. RandView GONE in liest): Marker zuverlässig synchronisieren
        if (ja) marke(c, false);
        else if (wirkt) marke(c, true);
    }

    /** Vor (oder nach) addView aufrufen. Die Markierung hängt an der Fläche des Fensters, und die legt Android bei jedem
     *  Einblenden neu an: im OnPreDrawListener nur dann eine Transaction anwenden, wenn sich die SurfaceControl-Instanz
     *  oder imBild wirklich geändert hat (kein Disk-I/O und keine Transaction pro Frame). */
    static void fenster(View v) {
        if (SETZEN == null) {
            marke(v.getContext(), false); // von vor einem Android-Update
            return;
        }
        if (FENSTER.containsKey(v)) return;
        Stand st = new Stand();
        FENSTER.put(v, st);
        ViewTreeObserver.OnPreDrawListener l = () -> { setzen(v); return true; };
        v.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View x) {
                st.sc = new WeakReference<>(null);
                x.getViewTreeObserver().addOnPreDrawListener(l);
            }
            @Override public void onViewDetachedFromWindow(View x) {
                st.sc = new WeakReference<>(null);
                ViewTreeObserver vto = x.getViewTreeObserver();
                if (vto.isAlive()) vto.removeOnPreDrawListener(l);
            }
        });
        if (v.isAttachedToWindow()) v.getViewTreeObserver().addOnPreDrawListener(l);
    }

    private static void setzen(View v) {
        if (Build.VERSION.SDK_INT < 33 || SETZEN == null || WURZEL == null) return;
        Stand st = FENSTER.get(v);
        try {
            AttachedSurfaceControl wurzel = v.getRootSurfaceControl();
            if (wurzel == null) return;
            SurfaceControl sc = (SurfaceControl) WURZEL.invoke(wurzel);
            if (sc == null || !sc.isValid()) return;
            boolean drin = imBild || v instanceof Ausnahme && ((Ausnahme) v).inAufnahme();
            if (st != null && st.sc.get() == sc && st.imBild == drin) return;
            try (SurfaceControl.Transaction t = new SurfaceControl.Transaction()) {
                SETZEN.invoke(t, sc, !drin);
                if (!wurzel.applyTransactionOnDraw(t)) return;
            }
            if (st != null) {
                st.sc = new WeakReference<>(sc);
                st.imBild = drin;
            }
            wirkt = true;
            marke(v.getContext(), !imBild);
        } catch (Throwable e) {
            RandDienst.log("unsichtbar geht nicht: " + e);
            wirkt = false;
            marke(v.getContext(), false);
        }
    }

    private static void marke(Context c, boolean soll) {
        if (markeAufPlatte != null && markeAufPlatte == soll) return;
        File dir = c.getExternalFilesDir(null);
        if (dir == null) return;
        File merk = new File(dir, "unsichtbar");
        try {
            if (soll) {
                if (!merk.exists() && !merk.createNewFile()) return;
            } else {
                if (merk.exists() && !merk.delete()) return;
            }
            markeAufPlatte = soll;
        } catch (Exception e) {
            markeAufPlatte = null;
        }
    }
}
