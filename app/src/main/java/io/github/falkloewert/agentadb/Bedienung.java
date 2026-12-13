package io.github.falkloewert.agentadb;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Aufrufe an die Bedienungshilfe, nur über `agent-adb ui` (Hülle, blau):
 *  am broadcast -n io.github.falkloewert.agentadb/.Bedienung --es befehl status|baum|geste [--es punkte "x,y,ms;…"]
 *  Ergebnis 1: erledigt (baum: XML im Ergebnistext), 0: Bedienungshilfe nicht aktiv, 2: Fehler (Text im Ergebnis),
 *  3: Baum unvollständig (ein App-Fenster verbirgt seine Knoten), agent-adb ui nimmt dann uiautomator.
 *  Den Baum liest am broadcast direkt aus, ohne Datei auf /sdcard (kostete ~150 ms mehr).
 *  Die Geste läuft asynchron, am broadcast kehrt erst nach dem Loslassen zurück. */
public class Bedienung extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        Bedienhilfe h = Bedienhilfe.da;
        String befehl = String.valueOf(i.getStringExtra("befehl"));
        if (h == null) { setResult(0, "nicht aktiv", null); return; }
        switch (befehl) {
            case "status" -> setResult(1, "aktiv", null);
            case "baum" -> {
                try {
                    String xml = h.baum();
                    if (xml == null) setResult(2, "kein Fenster lesbar", null);
                    else if (xml.isEmpty()) setResult(3, "unvollständig", null);
                    else setResult(1, xml, null);
                } catch (Exception e) {
                    setResult(2, String.valueOf(e), null);
                }
            }
            case "geste" -> {
                PendingResult r = goAsync();
                h.geste(String.valueOf(i.getStringExtra("punkte")), fehler -> {
                    r.setResult(fehler == null ? 1 : 2, fehler, null);
                    r.finish();
                });
            }
            default -> setResult(2, "befehl unbekannt: " + befehl, null);
        }
    }
}
