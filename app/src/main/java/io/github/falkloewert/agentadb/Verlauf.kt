package io.github.falkloewert.agentadb

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Date

/** Wer auf das Gerät wartet, Zeiten in s. */
class Wer(val titel: String, val zweck: String, val seit: Long, val link: String?)

/** Ein Lauf eines Agenten (agent-adb start … ende). zustand: laeuft, beendet, unbekannt; ergebnis: fertig, abgebrochen. */
class Lauf(
    val titel: String, val zweck: String, val link: String?, val von: Long, val bis: Long, val zustand: String,
    val ergebnis: String?, val satz: String, val wartete: Long, val halts: Int, val haltzeit: Long, val fragen: Int,
    val lesen: Int, val befehle: List<Pair<String, Int>>,
)

/** files/verlauf.json, schreibt agent-adb bei start und ende (Läufe und Warteschlange zu dem Zeitpunkt, nicht live). */
class Verlauf(val stand: Long, val wartend: List<Wer>, val laeufe: List<Lauf>, val datei: Pair<Long, Long>) {
    companion object {
        /** Neuer Stand, wenn sich die Datei gegenüber alt geändert hat; gibt alt zurück, wenn unverändert, null wenn gelöscht.
         *  Halb geschrieben (adb push läuft): behält alt und liest beim nächsten Mal erneut. */
        fun laden(c: Context, alt: Verlauf?): Verlauf? {
            val f = File(c.getExternalFilesDir(null) ?: return alt, "verlauf.json")
            if (!f.exists()) return null
            val k = f.lastModified() to f.length()
            if (k == alt?.datei) return alt
            return try {
                lesen(JSONObject(f.readText()), k)
            } catch (e: Exception) {
                alt
            }
        }

        private fun text(o: JSONObject, k: String) = if (o.isNull(k)) null else o.optString(k)

        private fun wer(o: JSONObject) = Wer(o.optString("titel"), o.optString("zweck"), o.optLong("seit"), text(o, "link"))

        private fun <T> liste(a: JSONArray?, f: (Int) -> T) = (0 until (a?.length() ?: 0)).map(f)

        internal fun lesen(j: JSONObject, datei: Pair<Long, Long>) = Verlauf(
            j.optLong("stand"),
            liste(j.optJSONArray("wartend")) { wer(j.getJSONArray("wartend").getJSONObject(it)) },
            liste(j.optJSONArray("laeufe")) {
                val l = j.getJSONArray("laeufe").getJSONObject(it)
                Lauf(
                    l.optString("titel"), l.optString("zweck"), text(l, "link"), l.optLong("von"), l.optLong("bis"),
                    l.optString("zustand"), text(l, "ergebnis"), l.optString("satz"), l.optLong("wartete"), l.optInt("halts"),
                    l.optLong("haltzeit"), l.optInt("fragen"), l.optInt("lesen"),
                    liste(l.optJSONArray("befehle")) { i -> l.getJSONArray("befehle").getJSONArray(i).let { b -> b.getString(0) to b.getInt(1) } },
                )
            },
            datei,
        )
    }
}

/** Wie bei GitHub Actions: Zustand und Ergebnis zusammen als ein Zeichen, immer mit Farbe, Symbol und Wort.
 *  Zwei Farbsätze: kräftig hell mit dunklem Symbol im Dunkelmodus, dunkel mit weißem Symbol im Hellmodus (Kontrast). */
private enum class Art(val dunkel: Color, val hell: Color, val wort: Int) {
    Wartet(Color(0xFFD4A72C), Color(0xFF9A6700), R.string.waiting_label),
    Laeuft(Color(0xFF4C8DFF), Color(0xFF0969DA), R.string.run_running),
    Fertig(Color(0xFF3DDC84), Color(0xFF1A7F37), R.string.run_done),
    Abgebrochen(Color(0xFF9E9E9E), Color(0xFF6E7781), R.string.run_cancelled),
    OhneEnde(Color(0xFFFF6B60), Color(0xFFCF222E), R.string.run_no_end),  // rot, orange heißt am Rand Frage
}

/** aktiv: die App zeigt gerade einen Agenten. Sonst ist ein „läuft“ aus dem letzten Stand veraltet (Agent abgestürzt). */
private fun Lauf.art(aktiv: Boolean) = when {
    zustand == "laeuft" -> if (aktiv) Art.Laeuft else Art.OhneEnde
    zustand == "unbekannt" -> Art.OhneEnde
    ergebnis == "abgebrochen" -> Art.Abgebrochen
    else -> Art.Fertig
}

private val Art.symbol: ImageVector get() = when (this) {
    Art.Wartet -> Symbol.sanduhr
    Art.Laeuft -> Symbol.spielen
    Art.Fertig -> Symbol.haken
    Art.Abgebrochen -> Symbol.strich
    Art.OhneEnde -> Symbol.frage
}

@Composable
private fun Zeichen(art: Art, groesse: Dp) {
    val dunkel = isSystemInDarkTheme()
    Box(Modifier.size(groesse).background(if (dunkel) art.dunkel else art.hell, CircleShape), contentAlignment = Alignment.Center) {
        Icon(art.symbol, null, Modifier.size(groesse * 0.62f), tint = if (dunkel) Color(0xFF1B1B1B) else Color.White)
    }
}

private fun uhr(c: Context, s: Long): String = android.text.format.DateFormat.getTimeFormat(c).format(Date(s * 1000))

/** „18:02–18:20“ (in derselben Minute nur „18:02“), an anderen Tagen mit Datum davor; läuft: „seit 18:02“. */
private fun spanne(c: Context, l: Lauf, art: Art): String {
    val tag = if (DateUtils.isToday(l.von * 1000)) "" else DateUtils.formatDateTime(
        c, l.von * 1000, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_NO_YEAR or DateUtils.FORMAT_ABBREV_MONTH,
    ) + ", "
    val von = uhr(c, l.von)
    val bis = uhr(c, l.bis)
    return tag + when {
        art == Art.Laeuft -> c.getString(R.string.since, von)
        von == bis -> von
        else -> "$von–$bis"
    }
}

private fun dauer(c: Context, s: Long): String = when {
    s < 60 -> c.getString(R.string.dur_less)
    s < 3600 -> c.getString(R.string.dur_min, s / 60)
    s % 3600 < 60 -> c.getString(R.string.dur_h_only, s / 3600)
    else -> c.getString(R.string.dur_h, s / 3600, s % 3600 / 60)
}

/** „gerade eben“, „vor 5 Min.“, „vor 3 Std.“, „vor 2 Tg.“ */
private fun her(c: Context, s: Long): String = when {
    s < 60 -> c.getString(R.string.ago_now)
    s < 3600 -> c.getString(R.string.ago_min, s / 60)
    s < 86_400 -> c.getString(R.string.ago_h, s / 3600)
    else -> c.getString(R.string.ago_d, s / 86_400)
}

/** Eine Zeile der Liste wie bei GitHub: Zeichen, Zweck als Titel (unterscheidet die Läufe), darunter Zustand · Zeit · Thread. */
@Composable
private fun LaufZeile(nr: Int, anzahl: Int, art: Art, zweck: String, titel: String, zeit: String, klick: (() -> Unit)?) {
    Zeile(nr, anzahl, klick) {
        Zeichen(art, 24.dp)
        Column(Modifier.weight(1f)) {
            Text(zweck.ifEmpty { titel }, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Klein(listOfNotNull(stringResource(art.wort), zeit, titel.takeIf { zweck.isNotEmpty() }).joinToString(" · "), maxLines = 1)
        }
        if (klick != null) Icon(Symbol.weiter, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun chat(c: Context, link: String) {
    if (!link.startsWith("https://")) return
    try {
        c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) { }
}

/** Bereich auf dem Startbildschirm: Stand, wer auf das Gerät wartet, darunter die letzten Läufe. */
@Composable
internal fun VerlaufBereich(v: Verlauf?, aktiv: Boolean, alle: Boolean, alleZeigen: (Boolean) -> Unit, oeffnen: (Lauf) -> Unit) {
    val c = LocalContext.current
    Kopf(Symbol.uhr, stringResource(R.string.history))
    if (v == null || v.laeufe.isEmpty() && v.wartend.isEmpty()) {
        Zeile(0, 1) { Klein(stringResource(R.string.no_runs)) }
        return
    }
    Klein(stringResource(R.string.as_of, uhr(c, v.stand)), Modifier.fillMaxWidth().padding(start = 16.dp, bottom = 8.dp))
    val zeigen = if (alle) v.laeufe else v.laeufe.take(5)
    // Uhr für „vor …“: läuft mit, solange der Bildschirm offen ist
    var jetzt by remember { mutableLongStateOf(System.currentTimeMillis() / 1000) }
    LaunchedEffect(Unit) {
        while (true) {
            jetzt = System.currentTimeMillis() / 1000
            delay(5000)
        }
    }
    val n = v.wartend.size + zeigen.size
    v.wartend.forEachIndexed { i, w ->
        val link = w.link?.takeIf { it.startsWith("https://") }
        LaufZeile(i, n, Art.Wartet, w.zweck, w.titel, stringResource(R.string.since, uhr(c, w.seit)), link?.let { { chat(c, it) } })
    }
    zeigen.forEachIndexed { i, l ->
        val art = l.art(aktiv)
        val zeit = if (art == Art.Laeuft) spanne(c, l, art) else her(c, maxOf(0L, jetzt - l.bis))
        LaufZeile(v.wartend.size + i, n, art, l.zweck, l.titel, zeit) { oeffnen(l) }
    }
    if (v.laeufe.size > 5) TextButton({ alleZeigen(!alle) }) {
        Text(if (alle) stringResource(R.string.show_fewer) else stringResource(R.string.show_all, v.laeufe.size))
    }
}

/** Detail eines Laufs, wie ein Workflow-Lauf bei GitHub Actions: oben Ergebnis, darunter Zeiten und Schritte. */
@Composable
internal fun LaufDetail(l: Lauf, aktiv: Boolean, stand: Long, zurueck: () -> Unit) {
    val c = LocalContext.current
    val art = l.art(aktiv)
    Column(Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(zurueck) { Icon(Symbol.zurueck, stringResource(R.string.back)) }
            Text(stringResource(R.string.run), style = MaterialTheme.typography.titleLarge)
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Zeichen(art, 28.dp)
            Text(stringResource(art.wort), style = MaterialTheme.typography.titleMedium)
        }
        Text(l.zweck.ifEmpty { l.titel }, Modifier.padding(start = 8.dp, top = 8.dp), style = MaterialTheme.typography.headlineSmall)
        if (l.zweck.isNotEmpty()) Text(l.titel, Modifier.padding(start = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        val link = l.link?.takeIf { it.startsWith("https://") }
        if (link != null) FilledTonalButton({ chat(c, link) }, Modifier.padding(start = 8.dp, top = 12.dp)) { Text(stringResource(R.string.open_chat)) }

        Kopf(Symbol.kreis, stringResource(R.string.result))
        Zeile(0, 1) {
            Text(when {
                art == Art.Laeuft -> stringResource(R.string.result_running, uhr(c, stand))
                art == Art.OhneEnde -> stringResource(R.string.result_no_end, uhr(c, l.bis))
                l.satz.isNotEmpty() -> l.satz
                else -> stringResource(R.string.result_none)
            })
        }

        Kopf(Symbol.uhr, stringResource(R.string.details))
        val zeilen = listOf(
            stringResource(R.string.time) to spanne(c, l, art) + if (art == Art.Laeuft) "" else " (" + dauer(c, maxOf(0L, l.bis - l.von)) + ")",
            stringResource(R.string.queued) to if (l.wartete > 0) dauer(c, l.wartete) else "–",
            stringResource(R.string.halts) to if (l.halts > 0) stringResource(R.string.halts_value, l.halts, dauer(c, l.haltzeit)) else "–",
            stringResource(R.string.questions) to if (l.fragen > 0) l.fragen.toString() else "–",
        )
        zeilen.forEachIndexed { i, (name, wert) ->
            Zeile(i, zeilen.size) {
                Text(name, Modifier.weight(1f))
                Text(wert, fontWeight = FontWeight.Medium)
            }
        }

        Kopf(Symbol.liste, stringResource(R.string.commands))
        val schritte = l.befehle + if (l.lesen > 0) listOf(stringResource(R.string.commands_reading) to l.lesen) else emptyList()
        if (schritte.isEmpty()) Zeile(0, 1) { Text(stringResource(R.string.commands_none)) }
        schritte.forEachIndexed { i, (name, anzahl) ->
            Zeile(i, schritte.size) {
                val befehl = i < l.befehle.size && name != "?"  // „?“: unbekannter Befehl, Name bleibt aus Datenschutz weg
                Text(if (name == "?") stringResource(R.string.commands_other) else name, Modifier.weight(1f), fontFamily = if (befehl) FontFamily.Monospace else null)
                Text("×$anzahl", fontWeight = FontWeight.Medium)
            }
        }
        Klein(stringResource(R.string.commands_note), Modifier.padding(start = 16.dp, top = 4.dp))
        Spacer(Modifier.height(32.dp))
    }
}
