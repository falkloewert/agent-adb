package io.github.falkloewert.agentadb;

import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/** Knopf einer Meldung: schreibt "<frage-id>:<antwort>" nach files/antwort (agent-adb liest es per adb), räumt die Meldung weg
 *  und sagt es der Blase (im Halt: Fortsetzen oder Stoppen). Überlebt auch einen Prozess-Neustart zwischen Meldung und Tipp. */
public class Antwort extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        String antwort = intent == null ? null : intent.getStringExtra("antwort");
        if (antwort == null) return;
        File dir = c.getExternalFilesDir(null);
        if (dir == null) return; // Speicher nicht bereit: Meldung bleibt, Knopf geht beim nächsten Tippen
        if (!schreibe(dir, "antwort", antwort)) return;
        c.getSystemService(NotificationManager.class).cancel(Meldung.ID);
        if (!Blase.ausMeldung(antwort) && antwort.endsWith(":stop") && RandDienst.aktuell == null) {
            // Prozess wurde seit der Meldung neu gestartet (Blase.laufend == null): Zustand und DND trotzdem sauber aufräumen
            schreibe(dir, "zustand", "getrennt");
            Ruhe.setze(c, false);
        }
    }

    private static boolean schreibe(File dir, String name, String inhalt) {
        File tmp = new File(dir, name + ".tmp");
        try (FileOutputStream o = new FileOutputStream(tmp)) {
            o.write(inhalt.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            tmp.delete();
            return false;
        }
        if (tmp.renameTo(new File(dir, name))) return true;
        tmp.delete();
        return false;
    }
}
