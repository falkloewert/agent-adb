package io.github.falkloewert.agentadb;

import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/** Knopf einer Meldung: schreibt "<frage-id>:<antwort>" nach files/antwort (agent-adb liest es per adb), räumt die Meldung weg
 *  und sagt es der Blase (im Halt: Fortsetzen oder Stoppen). */
public class Antwort extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        File dir = c.getExternalFilesDir(null);
        if (dir == null) return; // Speicher nicht bereit: Meldung bleibt, Knopf geht beim nächsten Tippen
        File tmp = new File(dir, "antwort.tmp");
        try (FileOutputStream o = new FileOutputStream(tmp)) {
            o.write(intent.getStringExtra("antwort").getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            return;
        }
        if (!tmp.renameTo(new File(dir, "antwort"))) return;
        c.getSystemService(NotificationManager.class).cancel(Meldung.ID);
        Blase.ausMeldung(intent.getStringExtra("antwort")); // Blase sofort aus dem Halt, nicht erst beim nächsten Befehl des Agenten
    }
}
