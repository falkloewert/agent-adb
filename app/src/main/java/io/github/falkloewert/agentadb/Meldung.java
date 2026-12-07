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

/** Meldung wie per ntfy, nur ohne Internet. Start: am broadcast -f 0x20 -n io.github.falkloewert.agentadb/.Meldung --es meldung '<json>'
 *  json: {"titel", "text", "prio" (5 dringend, sonst normal), "knoepfe": [["Erledigt", "123:ok"], …],
 *  "uhr": ms (Zeitanzeige), "rueckwaerts": true (Uhr zählt bis uhr herunter, sonst seit uhr hoch)}. Ohne Titel: Meldung weg.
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

    private void zeige(Context c, Intent intent) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("meldung", c.getString(R.string.channel_messages), NotificationManager.IMPORTANCE_DEFAULT));
        nm.createNotificationChannel(new NotificationChannel("dringend", c.getString(R.string.channel_urgent), NotificationManager.IMPORTANCE_HIGH));
        nm.cancel(ID); // neue statt aktualisierte Meldung, sonst kein Ton
        setResultCode(0);
        try {
            JSONObject m = new JSONObject(intent.getStringExtra("meldung"));
            if (!m.has("titel")) { setResultCode(1); return; }
            String kanal = m.optInt("prio", 3) >= 5 ? "dringend" : "meldung";
            Notification.Builder b = new Notification.Builder(c, kanal)
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle(m.getString("titel"))
                    .setContentText(m.optString("text"))
                    .setStyle(new Notification.BigTextStyle().bigText(m.optString("text")))
                    .setCategory(kanal.equals("dringend") ? Notification.CATEGORY_REMINDER : Notification.CATEGORY_STATUS);
            if (m.has("uhr")) {
                b.setWhen(m.getLong("uhr")).setShowWhen(true).setUsesChronometer(true)
                        .setChronometerCountDown(m.optBoolean("rueckwaerts"));
            }
            JSONArray k = m.optJSONArray("knoepfe");
            for (int i = 0; k != null && i < k.length(); i++) {
                Intent a = new Intent(c, Antwort.class).putExtra("antwort", k.getJSONArray(i).getString(1));
                PendingIntent pi = PendingIntent.getBroadcast(c, i, a, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                b.addAction(new Notification.Action.Builder(null, k.getJSONArray(i).getString(0), pi).build());
            }
            nm.notify(ID, b.build());
            if (nm.areNotificationsEnabled() && nm.getNotificationChannel(kanal).getImportance() != NotificationManager.IMPORTANCE_NONE)
                setResultCode(1);
        } catch (Exception e) {
            setResultData(String.valueOf(e));
        }
    }
}
