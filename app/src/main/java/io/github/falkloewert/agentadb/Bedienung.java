package io.github.falkloewert.agentadb;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** Aufrufe an die Bedienungshilfe, nur über `agent-adb ui` (Hülle, blau):
 *  am broadcast -n io.github.falkloewert.agentadb/.Bedienung --es befehl status|baum|geste|text [--es punkte "x,y,ms;…"]
 *  text: --es b64 <Text in Base64, UTF-8> --es weg setzen|einfuegen [--es rahmen l,t,r,b], Ergebnis der Rahmen des Felds
 *  (Bedienhilfe.text); Base64, damit Shell und am keine Zeichen verschlucken.
 *  Ergebnis 1: erledigt (baum: XML im Ergebnistext), 0: Bedienungshilfe nicht aktiv, 2: Fehler (Text im Ergebnis),
 *  3: Baum unvollständig oder zu groß für Binder (ein App-Fenster verbirgt seine Knoten), agent-adb ui nimmt dann uiautomator.
 *  Den Baum liest am broadcast direkt aus, ohne Datei auf /sdcard (kostete ~150 ms mehr).
 *  Baum und Gesten laufen asynchron, damit der Hauptthread von Blase und Rand frei bleibt. */
public class Bedienung extends BroadcastReceiver {
    private static final ExecutorService ARBEIT = Executors.newSingleThreadExecutor();
    /** Binder-Puffer pro Prozess ist 1 MB (UTF-16 = 2 Byte/Zeichen): darüber lieber sauber auf uiautomator ausweichen
     *  statt uncatchbare TransactionTooLargeException in ActivityThread. */
    private static final int MAX_XML_ZEICHEN = 350_000;

    @Override
    public void onReceive(Context c, Intent i) {
        Bedienhilfe h = Bedienhilfe.da;
        String befehl = String.valueOf(i.getStringExtra("befehl"));
        if (h == null) { setResult(0, "nicht aktiv", null); return; }
        switch (befehl) {
            case "status" -> setResult(1, "aktiv", null);
            case "baum" -> {
                PendingResult r = goAsync();
                AtomicBoolean fertig = new AtomicBoolean();
                ARBEIT.execute(() -> {
                    try {
                        String xml = h.baum();
                        if (xml == null) abschliessen(r, fertig, 2, "kein Fenster lesbar");
                        else if (xml.isEmpty()) abschliessen(r, fertig, 3, "unvollständig");
                        else if (xml.length() > MAX_XML_ZEICHEN) abschliessen(r, fertig, 3, "zu groß");
                        else abschliessen(r, fertig, 1, xml);
                    } catch (Throwable e) {
                        abschliessen(r, fertig, 2, String.valueOf(e));
                    }
                });
            }
            case "geste" -> {
                PendingResult r = goAsync();
                AtomicBoolean fertig = new AtomicBoolean();
                try {
                    h.geste(String.valueOf(i.getStringExtra("punkte")), fehler ->
                            abschliessen(r, fertig, fehler == null ? 1 : 2, fehler));
                } catch (Throwable e) {
                    abschliessen(r, fertig, 2, String.valueOf(e));
                }
            }
            case "text" -> {
                try {
                    String b64 = i.getStringExtra("b64");
                    if (b64 == null) { setResult(2, "b64 fehlt", null); return; }
                    String t = new String(android.util.Base64.decode(b64, android.util.Base64.DEFAULT),
                            java.nio.charset.StandardCharsets.UTF_8);
                    String rahmen = i.getStringExtra("rahmen");
                    PendingResult r = goAsync(); // die App prüft das Feld nach, ohne ihren Hauptthread anzuhalten
                    AtomicBoolean fertig = new AtomicBoolean();
                    try {
                        h.text(rahmen == null ? "" : rahmen, String.valueOf(i.getStringExtra("weg")), t, e -> {
                            String msg = e == null ? "" : e;
                            abschliessen(r, fertig, msg.startsWith("!") ? 2 : 1, msg.replaceFirst("^!", ""));
                        });
                    } catch (Throwable e) {
                        abschliessen(r, fertig, 2, e.getMessage() != null ? e.getMessage() : String.valueOf(e));
                    }
                } catch (Throwable e) {
                    setResult(2, e.getMessage() != null ? e.getMessage() : String.valueOf(e), null);
                }
            }
            default -> setResult(2, "befehl unbekannt: " + befehl, null);
        }
    }

    private static void abschliessen(PendingResult r, AtomicBoolean fertig, int code, String daten) {
        if (!fertig.compareAndSet(false, true)) return;
        try {
            r.setResult(code, daten, null);
        } finally {
            r.finish();
        }
    }
}
