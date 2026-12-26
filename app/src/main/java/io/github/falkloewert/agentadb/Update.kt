package io.github.falkloewert.agentadb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/** „Nach Update suchen“: neuestes GitHub-Release des öffentlichen Repos, APK direkt in eine Installationssitzung. Die einzige
 *  Stelle der App mit Netz, und nur auf Knopfdruck. Die Signatur prüft Android: nur dieselbe Unterschrift geht darüber. */
internal object Update {
    private const val NEUESTES = "https://api.github.com/repos/falkloewert/agent-adb/releases/latest"

    sealed interface Stand {
        data object Ruht : Stand
        data object Sucht : Stand
        data object Aktuell : Stand
        data class Neu(val version: String, val url: String) : Stand
        data class Laedt(val prozent: Int) : Stand
        data class Fehler(val text: Int) : Stand
    }

    var stand by mutableStateOf<Stand>(Stand.Ruht)

    /** 0.10.0 ist neuer als 0.9.1; Zusätze wie -beta zählen nicht. */
    fun neuer(dort: String, hier: String): Boolean {
        fun teile(v: String) = v.removePrefix("v").substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val a = teile(dort)
        val b = teile(hier)
        for (i in 0 until maxOf(a.size, b.size)) {
            val d = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }

    private fun verbinde(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 10_000
        readTimeout = 20_000
        setRequestProperty("User-Agent", "agent-adb")
        if (responseCode != 200) throw java.io.IOException("HTTP $responseCode")
    }

    fun suchen(hier: String) {
        stand = Stand.Sucht
        thread {
            stand = try {
                val r = JSONObject(verbinde(NEUESTES).inputStream.bufferedReader().use { it.readText() })
                val version = r.getString("tag_name").removePrefix("v")
                if (!neuer(version, hier)) Stand.Aktuell else {
                    val a = r.getJSONArray("assets")
                    val apk = (0 until a.length()).map { a.getJSONObject(it) }.first { it.getString("name").endsWith(".apk") }
                    Stand.Neu(version, apk.getString("browser_download_url"))
                }
            } catch (e: Exception) {
                RandDienst.log("update suche: $e")
                Stand.Fehler(R.string.update_offline)
            }
        }
    }

    fun installieren(c: Context, url: String) {
        val app = c.applicationContext
        stand = Stand.Laedt(0)
        thread {
            val pi = app.packageManager.packageInstaller
            var id = -1
            try {
                val v = verbinde(url)
                val gesamt = v.contentLengthLong
                // auf das eigene Paket festgelegt: ein fremdes APK im Release würde sonst als neue App angeboten
                id = pi.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                    .apply { setAppPackageName(app.packageName) })
                pi.openSession(id).use { s ->
                    s.openWrite("agent-adb.apk", 0, -1).use { aus ->
                        v.inputStream.use { ein ->
                            val puffer = ByteArray(64 * 1024)
                            var da = 0L
                            while (true) {
                                val n = ein.read(puffer)
                                if (n < 0) break
                                aus.write(puffer, 0, n)
                                da += n
                                if (gesamt > 0) stand = Stand.Laedt((da * 100 / gesamt).toInt())
                            }
                        }
                        s.fsync(aus)
                    }
                    // veränderlich, weil das System Status und Bestätigungs-Intent einträgt; das Ziel ist fest
                    s.commit(PendingIntent.getBroadcast(app, id, Intent(app, Ergebnis::class.java),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE).intentSender)
                }
            } catch (e: Exception) {
                RandDienst.log("update laden: $e")
                try { if (id >= 0) pi.abandonSession(id) } catch (_: Exception) { }
                stand = Stand.Fehler(R.string.update_failed)
            }
        }
    }

    /** Antwort des Installers: erst will er die Zustimmung des Nutzers, dann meldet er nur noch Fehler (Erfolg beendet die App). */
    class Ergebnis : BroadcastReceiver() {
        @Suppress("DEPRECATION")
        override fun onReceive(c: Context, i: Intent) {
            val s = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
            RandDienst.log("update status $s ${i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
            stand = when (s) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)?.let { c.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    Stand.Ruht
                }
                PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> Stand.Ruht
                PackageInstaller.STATUS_FAILURE_CONFLICT -> Stand.Fehler(R.string.update_signature)
                else -> Stand.Fehler(R.string.update_failed)
            }
        }
    }
}

/** Abschnitt auf dem Startbildschirm. */
@Composable
internal fun UpdateBereich() {
    val c = LocalContext.current
    val hier = c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: ""
    val stand = Update.stand
    Kopf(Symbol.laden, stringResource(R.string.update))
    Zeile(0, 1) {
        Icon(Symbol.laden, null, tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.update_version, hier))
            Klein(when (stand) {
                Update.Stand.Ruht -> stringResource(R.string.update_summary)
                Update.Stand.Sucht -> stringResource(R.string.update_checking)
                Update.Stand.Aktuell -> stringResource(R.string.update_current)
                is Update.Stand.Neu -> stringResource(R.string.update_available, stand.version)
                is Update.Stand.Laedt -> stringResource(R.string.update_loading, stand.prozent)
                is Update.Stand.Fehler -> stringResource(stand.text)
            })
        }
        TextButton(
            onClick = { if (stand is Update.Stand.Neu) Update.installieren(c, stand.url) else Update.suchen(hier) },
            enabled = stand != Update.Stand.Sucht && stand !is Update.Stand.Laedt,
        ) { Text(stringResource(if (stand is Update.Stand.Neu) R.string.update_install else R.string.update_check)) }
    }
}
