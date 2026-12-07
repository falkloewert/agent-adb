package io.github.falkloewert.agentadb

import androidx.compose.ui.res.stringResource
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Startbildschirm: Verlauf der Läufe, Berechtigungen, Ansage (gilt für jeden Agenten, RandDienst liest sie), Rand testen. Stil nach sameerasw/essentials. */
class Start : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { Thema { Bildschirm() } }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Thema(inhalt: @Composable () -> Unit) {
    val dunkel = isSystemInDarkTheme()
    val c = LocalContext.current
    val farben: ColorScheme = when {
        Build.VERSION.SDK_INT >= 31 -> if (dunkel) dynamicDarkColorScheme(c) else dynamicLightColorScheme(c)
        dunkel -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialExpressiveTheme(colorScheme = farben, motionScheme = MotionScheme.expressive()) {
        // Surface setzt die Schriftfarbe passend zum Hintergrund, sonst ist freier Text im Dunkelmodus schwarz
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainer, content = inhalt)
    }
}

/** Farbe und Satz je Zustand, wie RandDienst sie zeigt. */
private fun randFarbe(z: String?): Color? = when (z) {
    "arbeitet", "gleich" -> Color(0xFF4C8DFF)
    "frage" -> Color(0xFFFF9800)
    "halt" -> Color(0xFFB388FF)
    "haengt" -> Color(0xFFFF3B30)
    "fertig" -> Color(0xFF3DDC84)
    "leerlauf" -> Color(0xFFFFFFFF)
    "liest" -> Color(0xFF9E9E9E)
    else -> null
}

private fun satz(z: String?): Int = when (z) {
    null -> R.string.status_ready
    "frage" -> R.string.status_question
    "halt" -> R.string.status_pause
    "leerlauf" -> R.string.status_idle
    "liest" -> R.string.status_reading
    "haengt" -> R.string.status_stuck
    "fertig" -> R.string.status_done
    else -> R.string.status_working
}

private fun darfZeichnen(c: Context) = Settings.canDrawOverlays(c)
private fun darfMelden(c: Context) = Build.VERSION.SDK_INT < 33 ||
    c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Bildschirm() {
    val c = LocalContext.current
    val e = remember { c.getSharedPreferences("einstellungen", Context.MODE_PRIVATE) }
    var stimme by remember { mutableStateOf(e.getBoolean("stimme", true)) }
    var laut by remember { mutableFloatStateOf(e.getInt("lautstaerke", 80).toFloat()) }
    var zustand by remember { mutableStateOf(RandDienst.aktuell) }
    var overlay by remember { mutableStateOf(darfZeichnen(c)) }
    var melden by remember { mutableStateOf(darfMelden(c)) }
    var test by remember { mutableStateOf<String?>(null) }
    var testJob by remember { mutableStateOf<Job?>(null) }
    var testlauf by remember { mutableStateOf(RandDienst.testlauf) }
    var verlauf by remember { mutableStateOf<Verlauf?>(null) }
    var offen by rememberSaveable { mutableStateOf<Long?>(null) }  // Beginn des Laufs: das Detail zeigt immer den neuesten Stand
    var alleLaeufe by rememberSaveable { mutableStateOf(false) }
    val rollen = rememberScrollState()  // hier oben, damit Zurück aus dem Detail an derselben Stelle landet
    val scope = rememberCoroutineScope()

    // ponytail: fragt jede Sekunde ab statt auf Ereignisse zu hören, reicht für einen Bildschirm, den man kurz öffnet
    LaunchedEffect(Unit) {
        while (true) {
            zustand = RandDienst.aktuell
            testlauf = RandDienst.testlauf
            overlay = darfZeichnen(c)
            melden = darfMelden(c)
            Verlauf.neu(c, verlauf)?.let { verlauf = it }
            delay(1000)
        }
    }
    val meldenAnfrage = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { melden = it }

    // Den Test beendet RandDienst selbst nach 3 s, auch wenn die App vorher zugeht; hier nur die Markierung am Knopf
    fun probe(z: String) {
        c.startForegroundService(Intent(c, RandDienst::class.java).putExtra("zustand", z).putExtra("test", true))
        testJob?.cancel()
        test = z
        zustand = z
        testlauf = true
        testJob = scope.launch { delay(3000); test = null }
    }
    val agentDran = zustand != null && !testlauf

    val detail = verlauf?.laeufe?.find { it.von == offen }
    BackHandler(detail != null) { offen = null }
    detail?.let { LaufDetail(it, agentDran, verlauf?.stand ?: 0) { offen = null }; return }

    Column(
        Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rollen).padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(24.dp))
        Held(zustand)
        Spacer(Modifier.height(16.dp))
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Medium)
        Text(stringResource(if (testlauf) R.string.test_running else satz(zustand)), color = MaterialTheme.colorScheme.onSurfaceVariant)


        Kopf(Symbol.schild, stringResource(R.string.permissions))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Kachel(Symbol.fenster, stringResource(R.string.perm_overlay), overlay, Modifier.weight(1f)) {
                c.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + c.packageName)))
            }
            Kachel(Symbol.glocke, stringResource(R.string.perm_notifications), melden, Modifier.weight(1f)) {
                if (Build.VERSION.SDK_INT >= 33) meldenAnfrage.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        // nach den Berechtigungen: eine fehlende (kräftige Kachel) bleibt oben sichtbar
        VerlaufBereich(verlauf, agentDran, alleLaeufe, { alleLaeufe = it }) { offen = it.von }

        Kopf(Symbol.lautsprecher, stringResource(R.string.announcements))
        Zeile(0, 2) {
            Icon(Symbol.mikro, null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.voice))
                Klein(stringResource(R.string.voice_summary))
            }
            Switch(
                stimme,
                { stimme = it; e.edit().putBoolean("stimme", it).apply() },
                thumbContent = if (stimme) {{ Icon(Symbol.haken, null, Modifier.size(SwitchDefaults.IconSize)) }} else null,
            )
        }
        Zeile(1, 2) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.volume, laut.toInt()))
                Klein(stringResource(R.string.volume_summary))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    fun setze(v: Float) { laut = v.coerceIn(0f, 100f); e.edit().putInt("lautstaerke", laut.toInt()).apply() }
                    IconButton({ setze(laut - 10) }, enabled = stimme) { Icon(Symbol.minus, stringResource(R.string.quieter)) }
                    Slider(laut, { setze(it) }, Modifier.weight(1f), enabled = stimme, valueRange = 0f..100f)
                    IconButton({ setze(laut + 10) }, enabled = stimme) { Icon(Symbol.plus, stringResource(R.string.louder)) }
                }
            }
        }

        Kopf(Symbol.kreis, stringResource(R.string.test_edge))
        Zeile(0, 1) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.test_edge_summary))
                if (agentDran) Klein(stringResource(R.string.test_blocked_agent))
                else if (!overlay) Klein(stringResource(R.string.test_blocked_overlay))
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
                    val wahl = listOf("arbeitet" to R.string.state_working, "frage" to R.string.state_question, "fertig" to R.string.state_done)
                    wahl.forEachIndexed { i, (z, name) ->
                        ToggleButton(
                            checked = test == z,
                            onCheckedChange = { probe(z) },
                            enabled = overlay && !agentDran,
                            modifier = Modifier.weight(1f),
                            shapes = when (i) {
                                0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                wahl.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                                else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                            },
                        ) { Text(stringResource(name)) }
                    }
                }
            }
        }

        Klein(
            stringResource(R.string.footer),
            Modifier.padding(vertical = 24.dp, horizontal = 8.dp),
        )
    }
}

/** Handy als Strichzeichnung auf einer langsam drehenden Keks-Form, der Rand leuchtet in der Farbe des Zustands. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Held(zustand: String?) {
    val s = MaterialTheme.colorScheme
    val unendlich = rememberInfiniteTransition()
    val drehung by unendlich.animateFloat(0f, 360f, infiniteRepeatable(tween(40_000, easing = LinearEasing)))
    val puls by unendlich.animateFloat(1f, 0.3f, infiniteRepeatable(tween(1000), RepeatMode.Reverse))
    val rand by animateColorAsState(randFarbe(zustand) ?: s.primary)
    val keks = MaterialShapes.Cookie9Sided.toShape()
    Box(Modifier.size(200.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxSize().graphicsLayer { rotationZ = drehung }.clip(keks).background(s.primaryContainer))
        Canvas(Modifier.size(78.dp, 130.dp)) {
            val d = density
            drawRoundRect(rand.copy(alpha = if (zustand == null) 1f else puls), cornerRadius = CornerRadius(20 * d), style = Stroke(5 * d))
            val innen = 8 * d
            drawRoundRect(
                s.onPrimaryContainer, Offset(innen, innen), Size(size.width - 2 * innen, size.height - 2 * innen),
                CornerRadius(13 * d), style = Stroke(2.5f * d),
            )
            drawCircle(s.onPrimaryContainer, 2.5f * d, Offset(size.width / 2, 18 * d))
            for ((i, b) in listOf(0.5f, 0.34f, 0.42f).withIndex()) {
                val y = size.height * 0.48f + i * 11 * d
                drawLine(s.onPrimaryContainer, Offset(size.width * 0.26f, y), Offset(size.width * (0.26f + b), y), 2.5f * d, StrokeCap.Round)
            }
        }
    }
}

@Composable
internal fun Kopf(symbol: ImageVector, text: String) {
    Row(
        Modifier.fillMaxWidth().padding(start = 8.dp, top = 28.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(symbol, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
        Text(text, style = MaterialTheme.typography.titleSmall)
    }
}

/** Kachel wie bei Essentials: kräftig = hier fehlt noch etwas (antippen erteilt), blass = erledigt. */
@Composable
private fun Kachel(symbol: ImageVector, name: String, ok: Boolean, modifier: Modifier, erteilen: () -> Unit) {
    val s = MaterialTheme.colorScheme
    Surface(
        onClick = erteilen, enabled = !ok, modifier = modifier.heightIn(min = 72.dp), shape = RoundedCornerShape(24.dp),
        color = if (ok) s.surfaceContainerHighest else s.primary, contentColor = if (ok) s.onSurface else s.onPrimary,
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(symbol, null)
            Column {
                Text(name, fontWeight = FontWeight.Medium)
                Text(stringResource(if (ok) R.string.granted else R.string.grant), fontSize = 12.sp)
            }
        }
    }
}

/** Zeile einer Gruppe: außen stark gerundet, innen knapp, mit schmalem Spalt dazwischen. */
@Composable
internal fun Zeile(nr: Int, anzahl: Int, klick: (() -> Unit)? = null, inhalt: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    val gross = 24.dp
    val klein = 6.dp
    val form = RoundedCornerShape(
        topStart = if (nr == 0) gross else klein, topEnd = if (nr == 0) gross else klein,
        bottomStart = if (nr == anzahl - 1) gross else klein, bottomEnd = if (nr == anzahl - 1) gross else klein,
    )
    val zeile = @Composable {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp), content = inhalt,
        )
    }
    val m = Modifier.fillMaxWidth().padding(bottom = 3.dp)
    val farbe = MaterialTheme.colorScheme.surfaceContainerHighest
    if (klick != null) Surface(klick, m, shape = form, color = farbe) { zeile() }
    else Surface(m, shape = form, color = farbe) { zeile() }
}

@Composable
internal fun Klein(text: String, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE) = Text(
    text, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    maxLines = maxLines, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
)

/** Eigene Strichsymbole statt der großen Icon-Bibliothek. */
internal object Symbol {
    private fun pfad(name: String, d: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
        addPathNodes(d), fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 2f,
        strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
    ).build()

    val schild = pfad("schild", "M12 3l8 3v6c0 5-3.5 8-8 9-4.5-1-8-4-8-9V6z")
    val fenster = pfad("fenster", "M7 3h10a4 4 0 014 4v10a4 4 0 01-4 4H7a4 4 0 01-4-4V7a4 4 0 014-4zM10 8h4a2 2 0 012 2v4a2 2 0 01-2 2h-4a2 2 0 01-2-2v-4a2 2 0 012-2z")
    val glocke = pfad("glocke", "M6 9a6 6 0 0112 0c0 6 2 7 2 7H4s2-1 2-7M10 20a2 2 0 004 0")
    val lautsprecher = pfad("lautsprecher", "M4 9v6h4l5 4V5L8 9zM16 9a4 4 0 010 6M19 6a8 8 0 010 12")
    val mikro = pfad("mikro", "M12 3a3 3 0 013 3v6a3 3 0 01-6 0V6a3 3 0 013-3zM5 11a7 7 0 0014 0M12 18v3")
    val kreis = pfad("kreis", "M12 3a9 9 0 1 1 0 18a9 9 0 1 1 0-18zM12 8a4 4 0 1 1 0 8a4 4 0 1 1 0-8z")
    val haken = pfad("haken", "M5 12l5 5 9-10")
    val minus = pfad("minus", "M5 12h14")
    val plus = pfad("plus", "M5 12h14M12 5v14")
    val uhr = pfad("uhr", "M12 3a9 9 0 1 1 0 18a9 9 0 1 1 0-18zM12 7v5l3 2")
    val liste = pfad("liste", "M9 6h11M9 12h11M9 18h11M4.5 6h.01M4.5 12h.01M4.5 18h.01")
    val zurueck = pfad("zurueck", "M15 5l-7 7 7 7")
    val weiter = pfad("weiter", "M9 5l7 7-7 7")
    val sanduhr = pfad("sanduhr", "M7 3h10M7 21h10M8 3c0 5 8 5 8 9s-8 4-8 9M16 3c0 5-8 5-8 9s8 4 8 9")
    val spielen = pfad("spielen", "M9 6l9 6-9 6z")
    val strich = pfad("strich", "M7 17L17 7")
    val frage = pfad("frage", "M9 9a3 3 0 1 1 4.2 2.7c-.7.4-1.2 1-1.2 1.8V14M12 18h.01")
}
