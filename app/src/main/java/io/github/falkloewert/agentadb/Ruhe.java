package io.github.falkloewert.agentadb;

import android.app.AutomaticZenRule;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.service.notification.Condition;
import android.service.notification.ZenPolicy;
import java.util.Map;

/** Eigener Nicht-stören-Modus „Agent arbeitet“, solange der Agent tippt (arbeitet, gleich, leerlauf): Benachrichtigungen
 *  landen still und ohne Banner in der Leiste, sonst rutscht ein Banner unter einen Tipp des Agenten. Anrufe von allen,
 *  Wiederholungsanrufer, Wecker und Medien (Ansage) kommen durch; der Anruf hält den Agenten dann selbst an (Blase).
 *  Frage, Halt, liest, fertig, aus: Modus aus, der Nutzer hat das Gerät oder soll die Meldung hören.
 *  Eine eigene Regel statt setInterruptionFilter: die Einstellungen des Nutzers für „Nicht stören“ bleiben unberührt.
 *  Ist schon ein anderer Modus an (Nutzer, Schlafenszeit), schaltet die App nichts.
 *  Nach Neustart oder Update (Prozess ohne Aufräumen beendet) schaltet Aufraeumen den Modus aus.
 *  Berechtigung: adb shell cmd notification allow_dnd io.github.falkloewert.agentadb (oder Kachel in der App). */
final class Ruhe {
    private static final Uri BEDINGUNG = Uri.parse("condition://io.github.falkloewert.agentadb/agent");

    static boolean darf(Context c) {
        return c.getSystemService(NotificationManager.class).isNotificationPolicyAccessGranted();
    }

    /** Hat der Nutzer die Regel in den Android-Einstellungen gelöscht? Ein Tipp auf die DND-Kachel setzt das zurück. */
    static boolean regelGeloescht(Context c) {
        return "-".equals(c.getSharedPreferences("einstellungen", Context.MODE_PRIVATE).getString("ruhe_regel", null));
    }

    static void regelZuruecksetzen(Context c) {
        SharedPreferences e = c.getSharedPreferences("einstellungen", Context.MODE_PRIVATE);
        if ("-".equals(e.getString("ruhe_regel", null))) e.edit().remove("ruhe_regel").apply();
    }

    /** Zum Zustand passend an- oder ausschalten. */
    static void zustand(Context c, String z) {
        setze(c, z != null && z.matches("arbeitet|gleich|leerlauf"));
    }

    static void setze(Context c, boolean an) {
        SharedPreferences e = c.getSharedPreferences("einstellungen", Context.MODE_PRIVATE);
        if (an == e.getBoolean("ruhe_an", false)) return; // zuerst, Start.kt prüft regelmäßig
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (!nm.isNotificationPolicyAccessGranted()) { // Zugriff entzogen: Android löscht unsere Regeln mit
            e.edit().remove("ruhe_regel").putBoolean("ruhe_an", false).apply();
            return;
        }
        try {
            // Ein anderer Modus ist schon an: nicht dazwischenfunken (und später nicht ausschalten, was wir nicht angeschaltet haben)
            if (an && nm.getCurrentInterruptionFilter() != NotificationManager.INTERRUPTION_FILTER_ALL) return;
            String id = regel(c, nm, e, an);
            if (id != null) nm.setAutomaticZenRuleState(id, new Condition(BEDINGUNG, c.getString(R.string.dnd_mode),
                    an ? Condition.STATE_TRUE : Condition.STATE_FALSE));
            e.edit().putBoolean("ruhe_an", id != null && an).apply();
            RandDienst.log("ruhe " + (an ? "an" : "aus") + (id == null ? " (keine Regel)" : ""));
        } catch (RuntimeException x) { // ruhe_an bleibt, wie es war: der nächste Zustand versucht es noch einmal
            RandDienst.log("ruhe fehler " + x);
        }
    }

    /** ID der eigenen Regel, legt sie beim ersten Einschalten an (danach steht sie unter Einstellungen → Modi).
     *  Prüft zuerst, ob eine Regel mit unserer BEDINGUNG schon im System existiert (z. B. nach Pref-Reset).
     *  Wurde sie bewusst gelöscht, merkt sich "-" das, bis der Nutzer die Kachel in der App wieder antippt. */
    private static String regel(Context c, NotificationManager nm, SharedPreferences e, boolean an) {
        String id = e.getString("ruhe_regel", null);
        if ("-".equals(id)) return null;
        if (id != null) {
            if (nm.getAutomaticZenRule(id) != null) return id;
            String gefunden = findeRegel(nm);
            if (gefunden != null) {
                e.edit().putString("ruhe_regel", gefunden).apply();
                return gefunden;
            }
            e.edit().putString("ruhe_regel", "-").apply();
            return null;
        }
        String gefunden = findeRegel(nm);
        if (gefunden != null) {
            e.edit().putString("ruhe_regel", gefunden).apply();
            return gefunden;
        }
        if (!an) return null;
        ZenPolicy p = new ZenPolicy.Builder()
                .allowCalls(ZenPolicy.PEOPLE_TYPE_ANYONE).allowRepeatCallers(true)
                .allowMessages(ZenPolicy.PEOPLE_TYPE_NONE).allowConversations(ZenPolicy.CONVERSATION_SENDERS_NONE)
                .allowAlarms(true).allowMedia(true).allowSystem(false).allowReminders(false).allowEvents(false)
                .showPeeking(false).showFullScreenIntent(false).showLights(false).showInAmbientDisplay(false)
                .showInNotificationList(true).showBadges(true).showStatusBarIcons(true)
                .build();
        AutomaticZenRule r = erstelleRegel(c, p);
        id = nm.addAutomaticZenRule(r);
        if (id != null) e.edit().putString("ruhe_regel", id).apply();
        return id;
    }

    private static String findeRegel(NotificationManager nm) {
        Map<String, AutomaticZenRule> alle = nm.getAutomaticZenRules();
        if (alle == null) return null;
        for (Map.Entry<String, AutomaticZenRule> entry : alle.entrySet()) {
            AutomaticZenRule rule = entry.getValue();
            if (rule != null && BEDINGUNG.equals(rule.getConditionId())) return entry.getKey();
        }
        return null;
    }

    @SuppressWarnings("deprecation")
    private static AutomaticZenRule erstelleRegel(Context c, ZenPolicy p) {
        if (Build.VERSION.SDK_INT >= 35) {
            return new AutomaticZenRule.Builder(c.getString(R.string.dnd_mode), BEDINGUNG)
                    .setConfigurationActivity(new ComponentName(c, Start.class))
                    .setZenPolicy(p)
                    .setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
                    .setType(AutomaticZenRule.TYPE_OTHER)
                    .setTriggerDescription(c.getString(R.string.perm_dnd))
                    .setEnabled(true)
                    .build();
        }
        return new AutomaticZenRule(c.getString(R.string.dnd_mode), null, new ComponentName(c, Start.class),
                BEDINGUNG, p, NotificationManager.INTERRUPTION_FILTER_PRIORITY, true);
    }

    /** BOOT_COMPLETED und MY_PACKAGE_REPLACED: kein Dienst läuft, also kein Agent, der tippt. */
    public static class Aufraeumen extends android.content.BroadcastReceiver {
        @Override
        public void onReceive(Context c, android.content.Intent i) {
            String a = i == null ? null : i.getAction();
            if (!android.content.Intent.ACTION_BOOT_COMPLETED.equals(a)
                    && !android.content.Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)) return;
            if (RandDienst.aktuell == null) setze(c, false);
        }
    }
}
