package io.github.falkloewert.agentadb;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import org.json.JSONArray;
import org.json.JSONObject;

/** App-Benachrichtigung mit Ton, Zeitanzeige und Knöpfen. Start: am broadcast -f 0x20 -n io.github.falkloewert.agentadb/.Meldung --es meldung '<json>'
 *  json: {"titel", "text", "prio" (5 dringend, sonst normal), "knoepfe": [["Weiter", "123:ok"], …],
 *  "uhr": ms (Zeitanzeige), "rueckwaerts": true (Uhr zählt bis uhr herunter, sonst seit uhr hoch),
 *  "halt": true (entfällt, solange die Blase im Halt steht, sie meldet dann selbst)}. Ohne Titel: Meldung weg.
 *  Jede Meldung ersetzt die vorige und klingelt. Knöpfe schreiben ihre Antwort nach files/antwort (Antwort.java).
 *  Ergebnis 1: Meldung ist sichtbar, 0: nicht (Benachrichtigungen aus, Kanal stumm, kaputtes JSON). */
public class Meldung extends BroadcastReceiver {
    static final int ID = 2;

    @Override
    public void onReceive(Context c, Intent intent) {
        long t0 = android.os.SystemClock.uptimeMillis();
        zeige(c, intent);
        RandDienst.log("meldung ergebnis=" + getResultCode() + " dauer=" + (android.os.SystemClock.uptimeMillis() - t0) + "ms");
    }

    static final int NACHFUEHREN = 0, LEISE = 1, LAUT = 2;

    static PendingIntent appOeffnen(Context c) {
        Intent i = new Intent(c, Start.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(c, 100, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** Meldung „Agent pausiert · noch n min“ der Blase, mit Fortsetzen und Agent stoppen. LAUT: neu, klappt oben auf
     *  (Kanal ohne Ton), LEISE: neu, nur in die Leiste (Anruf), NACHFUEHREN: nur, solange sie noch steht (weggewischt bleibt weg). */
    static void pause(Context c, String fid, int minuten, int art) {
        if (fid == null) return;
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        String kanal = art == LAUT ? "pause" : "pause_leise";
        if (art == NACHFUEHREN) {
            kanal = null;
            for (android.service.notification.StatusBarNotification n : nm.getActiveNotifications()) {
                String ch = n.getNotification().getChannelId();
                if (n.getId() == ID && ch != null && ch.startsWith("pause")) kanal = ch;
            }
            if (kanal == null) return;
        }
        NotificationChannel k = new NotificationChannel("pause", c.getString(R.string.paused_title), NotificationManager.IMPORTANCE_HIGH);
        k.setSound(null, null);
        k.enableVibration(false);
        nm.createNotificationChannel(k);
        nm.createNotificationChannel(new NotificationChannel("pause_leise", c.getString(R.string.paused_title), NotificationManager.IMPORTANCE_LOW));
        if (art != NACHFUEHREN) nm.cancel(ID); // ein Update klappt nicht auf
        Notification.Builder b = new Notification.Builder(c, kanal)
                .setSmallIcon(R.drawable.ic_stat_agent)
                .setContentTitle(c.getString(R.string.pause_note_title, minuten))
                .setContentText(c.getString(R.string.pause_note_text))
                .setContentIntent(appOeffnen(c))
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_STATUS);
        knopf(c, b, 0, c.getString(R.string.resume_agent), fid + ":weiter");
        knopf(c, b, 1, c.getString(R.string.stop_agent), fid + ":stop");
        nm.notify(ID, b.build());
    }

    /** Stille Meldung, warum die Blase weg ist: Pause nach n min abgelaufen, der Agent hat gestoppt. */
    static void abgelaufen(Context c, int minuten) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("pause_leise", c.getString(R.string.paused_title), NotificationManager.IMPORTANCE_LOW));
        nm.notify(ID, new Notification.Builder(c, "pause_leise")
                .setSmallIcon(R.drawable.ic_stat_agent)
                .setContentTitle(c.getString(R.string.expired_title))
                .setContentText(c.getString(R.string.expired_text, minuten))
                .setStyle(new Notification.BigTextStyle().bigText(c.getString(R.string.expired_text, minuten)))
                .setContentIntent(appOeffnen(c))
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_STATUS)
                .build());
    }

    /** Der Agent hat das Gerät 3 min nicht gebraucht, die App ist still aufs Auge gegangen: ersetzt „Agent arbeitet“ ohne Ton. */
    static void hintergrund(Context c, String fid) {
        if (fid == null) return;
        Notification.Builder b = still(c, c.getString(R.string.background_title), c.getString(R.string.background_text));
        knopf(c, b, 0, c.getString(R.string.need_phone), fid + ":pause");
        c.getSystemService(NotificationManager.class).notify(ID, b.build());
    }

    /** Die App hat den Lauf nach n min ohne agent-adb selbst beendet (RandDienst.verwaistBeenden). */
    static void beendet(Context c, int minuten) {
        c.getSystemService(NotificationManager.class).notify(ID, still(c, c.getString(R.string.orphaned_title),
                c.getString(R.string.orphaned_text, minuten)).setAutoCancel(true).build());
    }

    /** Der Nutzer hat getrennt (RandDienst.vonBlase): ersetzt „Agent arbeitet“ bzw. „pausiert“ ohne Ton. */
    static void getrennt(Context c) {
        c.getSystemService(NotificationManager.class).notify(ID, still(c, c.getString(R.string.disconnected_title),
                c.getString(R.string.disconnected_text)).setAutoCancel(true).build());
    }

    private static Notification.Builder still(Context c, String titel, String text) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("still", c.getString(R.string.channel_quiet), NotificationManager.IMPORTANCE_LOW));
        return new Notification.Builder(c, "still")
                .setSmallIcon(R.drawable.ic_stat_agent)
                .setContentTitle(titel)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(appOeffnen(c))
                .setCategory(Notification.CATEGORY_STATUS);
    }

    static void weg(Context c) { c.getSystemService(NotificationManager.class).cancel(ID); }

    private static void knopf(Context c, Notification.Builder b, int i, String text, String antwort) {
        Intent a = new Intent(c, Antwort.class).putExtra("antwort", antwort);
        PendingIntent pi = PendingIntent.getBroadcast(c, i, a, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        b.addAction(new Notification.Action.Builder(null, text, pi).build());
    }

    private void zeige(Context c, Intent intent) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("meldung", c.getString(R.string.channel_messages), NotificationManager.IMPORTANCE_DEFAULT));
        nm.createNotificationChannel(new NotificationChannel("dringend", c.getString(R.string.channel_urgent), NotificationManager.IMPORTANCE_HIGH));
        setResultCode(0);
        try {
            String roh = intent == null ? null : intent.getStringExtra("meldung");
            if (roh == null) return;
            JSONObject m = new JSONObject(roh);
            // Halt-Meldung von agent-adb: steht die Blase im Halt, meldet sie selbst (beim Zuklappen, mit Restzeit, ohne Ton)
            if (m.optBoolean("halt") && Blase.imHalt()) { setResultCode(1); return; }
            // Der Nutzer hat inzwischen getrennt: „Agent pausiert“ käme zu spät (fid aus dem ersten Knopf)
            JSONArray k = m.optJSONArray("knoepfe");
            if (m.optBoolean("halt") && k != null && k.length() > 0) {
                String fid = k.getJSONArray(0).getString(1).split(":")[0];
                if (RandDienst.getrennt(c, fid)) { setResultCode(1); return; }
            }
            nm.cancel(ID); // neue statt aktualisierte Meldung, sonst kein Ton
            if (!m.has("titel")) { setResultCode(1); return; }
            String kanal = m.optInt("prio", 3) >= 5 ? "dringend" : "meldung";
            Notification.Builder b = new Notification.Builder(c, kanal)
                    .setSmallIcon(R.drawable.ic_stat_agent)
                    .setContentTitle(m.getString("titel"))
                    .setContentText(m.optString("text"))
                    .setStyle(new Notification.BigTextStyle().bigText(m.optString("text")))
                    .setContentIntent(appOeffnen(c))
                    .setCategory(kanal.equals("dringend") ? Notification.CATEGORY_REMINDER : Notification.CATEGORY_STATUS);
            if (m.has("uhr")) {
                b.setWhen(m.getLong("uhr")).setShowWhen(true).setUsesChronometer(true)
                        .setChronometerCountDown(m.optBoolean("rueckwaerts"));
            }
            for (int i = 0; k != null && i < k.length(); i++) knopf(c, b, i, k.getJSONArray(i).getString(0), k.getJSONArray(i).getString(1));
            nm.notify(ID, b.build());
            if (nm.areNotificationsEnabled() && nm.getNotificationChannel(kanal).getImportance() != NotificationManager.IMPORTANCE_NONE)
                setResultCode(1);
        } catch (Exception e) {
            setResultData(String.valueOf(e));
        }
    }
}
