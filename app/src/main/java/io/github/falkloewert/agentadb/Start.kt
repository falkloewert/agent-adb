package io.github.falkloewert.agentadb

import androidx.compose.ui.res.stringResource
import android.Manifest
import android.content.ActivityNotFoundException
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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.ButtonDefaults
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Startbildschirm: Verlauf der Läufe, Berechtigungen, Ansage (gilt für jeden Agenten, RandDienst liest sie), Aussehen von Blase und Rand als eigene Seite. Stil nach sameerasw/essentials. */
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

/** Satz je Zustand, wie RandDienst ihn zeigt. */
private fun satz(z: String?): Int = when (z) {
    null -> R.string.status_ready
    "frage" -> R.string.status_question
    "halt" -> R.string.status_pause
    "leerlauf" -> R.string.status_idle
    "liest" -> R.string.status_reading
    "fertig" -> R.string.status_done
    else -> R.string.status_working
}

private fun darfZeichnen(c: Context) = Settings.canDrawOverlays(c)
private fun darfMelden(c: Context) = Build.VERSION.SDK_INT < 33 ||
    c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
private fun oeffne(c: Context, intent: Intent) {
    try { c.startActivity(intent) } catch (_: ActivityNotFoundException) { }
}
private fun meldungEinstellungen(c: Context) = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
    .putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Bildschirm() {
    val c = LocalContext.current
    val e = remember { c.getSharedPreferences("einstellungen", Context.MODE_PRIVATE) }
    var stimme by remember { mutableStateOf(e.getBoolean("stimme", true)) }
    var laut by remember { mutableFloatStateOf(e.getInt("lautstaerke", 80).toFloat()) }
    var wieHandy by remember { mutableStateOf(e.getBoolean("lautstaerke_handy", true)) }
    var zustand by remember { mutableStateOf(RandDienst.aktuell) }
    var overlay by remember { mutableStateOf(darfZeichnen(c)) }
    var melden by remember { mutableStateOf(darfMelden(c)) }
    var meldenGefragt by rememberSaveable { mutableStateOf(false) }
    var ruhe by remember { mutableStateOf(Ruhe.darf(c)) }
    var ruheGeloescht by remember { mutableStateOf(Ruhe.regelGeloescht(c)) }
    var bedienhilfe by remember { mutableStateOf(Bedienhilfe.da != null) }
    var testlauf by remember { mutableStateOf(RandDienst.testlauf) }
    var blasenTest by remember { mutableStateOf(RandDienst.blasentest) }
    var verlauf by remember { mutableStateOf<Verlauf?>(null) }
    var offen by rememberSaveable { mutableStateOf<Long?>(null) }  // Beginn des Laufs: das Detail zeigt immer den neuesten Stand
    var aussehen by rememberSaveable { mutableStateOf(false) }
    var alleLaeufe by rememberSaveable { mutableStateOf(false) }
    val rollen = rememberScrollState()  // hier oben, damit Zurück aus dem Detail an derselben Stelle landet
    val lebenszyklus = LocalLifecycleOwner.current

    // Fragt nur im Vordergrund (STARTED) jede Sekunde ab; im Hintergrund ruht die Schleife komplett
    LaunchedEffect(lebenszyklus) {
        lebenszyklus.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                zustand = RandDienst.aktuell
                testlauf = RandDienst.testlauf
                blasenTest = RandDienst.blasentest
                overlay = darfZeichnen(c)
                melden = darfMelden(c)
                ruhe = Ruhe.darf(c)
                ruheGeloescht = Ruhe.regelGeloescht(c)
                bedienhilfe = Bedienhilfe.da != null
                if (RandDienst.aktuell == null) Ruhe.setze(c, false) // Dienst ohne onDestroy gestorben: Modus nicht stehen lassen
                val geladen = withContext(Dispatchers.IO) { Verlauf.laden(c, verlauf) }
                if (geladen !== verlauf) verlauf = geladen
                delay(1000)
            }
        }
    }
    val meldenAnfrage = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        melden = it
        if (!it && meldenGefragt) oeffne(c, meldungEinstellungen(c))
        meldenGefragt = true
    }
    val agentDran = zustand != null && !testlauf

    BackHandler(aussehen) { aussehen = false }
    if (aussehen) { AussehenSeite(zustand, blasenTest, overlay, agentDran) { aussehen = false }; return }
    val detail = verlauf?.laeufe?.find { it.von == offen }
    BackHandler(detail != null) { offen = null }
    detail?.let { LaufDetail(it, agentDran, verlauf?.stand ?: 0) { offen = null }; return }

    Column(
        Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rollen).padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(24.dp))
        Held(zustand, zustand?.let { Color(Aussehen.randFarbe(e, it)) })
        Spacer(Modifier.height(16.dp))
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Medium)
        Text(stringResource(if (testlauf) R.string.test_running else satz(zustand)), color = MaterialTheme.colorScheme.onSurfaceVariant)


        Kopf(Symbol.schild, stringResource(R.string.permissions))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Kachel(Symbol.fenster, stringResource(R.string.perm_overlay), overlay, Modifier.weight(1f)) {
                oeffne(c, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + c.packageName)))
            }
            Kachel(Symbol.glocke, stringResource(R.string.perm_notifications), melden, Modifier.weight(1f)) {
                if (melden || Build.VERSION.SDK_INT < 33 || meldenGefragt) oeffne(c, meldungEinstellungen(c))
                else meldenAnfrage.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Kachel(
                Symbol.mond,
                stringResource(R.string.perm_dnd),
                ruhe && !ruheGeloescht,
                Modifier.weight(1f),
                status = stringResource(when {
                    ruhe && ruheGeloescht -> R.string.dnd_deleted
                    ruhe -> R.string.granted
                    else -> R.string.optional
                }),
                hervorheben = ruhe && ruheGeloescht,
            ) {
                Ruhe.regelZuruecksetzen(c)
                ruheGeloescht = false
                oeffne(c, Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            }
            Kachel(
                Symbol.hand,
                stringResource(R.string.perm_accessibility),
                bedienhilfe,
                Modifier.weight(1f),
                status = stringResource(if (bedienhilfe) R.string.active else R.string.optional),
                hervorheben = false,
            ) {
                oeffne(c, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }

        // nach den Berechtigungen: eine fehlende (kräftige Kachel) bleibt oben sichtbar
        VerlaufBereich(verlauf, agentDran, alleLaeufe, { alleLaeufe = it }) { offen = it.von }

        Kopf(Symbol.lautsprecher, stringResource(R.string.announcements))
        Zeile(0, 3) {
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
        Zeile(1, 3) {
            Icon(Symbol.lautsprecher, null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.volume_phone))
                Klein(stringResource(R.string.volume_phone_summary))
            }
            Switch(
                wieHandy,
                { wieHandy = it; e.edit().putBoolean("lautstaerke_handy", it).apply() },
                enabled = stimme,
                thumbContent = if (wieHandy) {{ Icon(Symbol.haken, null, Modifier.size(SwitchDefaults.IconSize)) }} else null,
            )
        }
        Zeile(2, 3) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.volume, laut.toInt()))
                Klein(stringResource(R.string.volume_summary))
                Regler(laut, 0f..100f, 10f, stringResource(R.string.quieter), stringResource(R.string.louder), stimme && !wieHandy) {
                    laut = it; e.edit().putInt("lautstaerke", it.toInt()).apply()
                }
            }
        }

        Kopf(Symbol.blase, stringResource(R.string.look))
        Zeile(0, 1, { aussehen = true }) {
            Icon(Symbol.blase, null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.look_entry))
                Klein(stringResource(R.string.look_entry_summary))
            }
            Icon(Symbol.weiter, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        UpdateBereich()
        Klein(
            stringResource(R.string.footer),
            Modifier.padding(vertical = 24.dp, horizontal = 8.dp),
        )
    }
}

/** Eigene Seite fürs Aussehen von Blase und Rand. Solange sie offen ist, laufen Blase und Rand als Test (die Leiste oben
 *  wählt den Zustand und bleibt beim Scrollen stehen); jede Einstellung wirkt sofort, Blase und Rand hören auf die
 *  Einstellungen. Zurück oder App verlassen beendet den Test. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AussehenSeite(zustand: String?, blasenTest: Boolean, overlay: Boolean, agentDran: Boolean, zurueck: () -> Unit) {
    val c = LocalContext.current
    val e = remember { c.getSharedPreferences("einstellungen", Context.MODE_PRIVATE) }
    var design by remember { mutableStateOf(Aussehen.design(e)) }
    var schema by remember { mutableStateOf(Aussehen.schema(e)) }
    var hell by remember { mutableStateOf(Aussehen.hell(e)) }
    var groesse by remember { mutableStateOf(e.getString("blase_groesse", null) ?: "m") }
    var zacken by remember { mutableFloatStateOf(Aussehen.zacken(e).toFloat()) }
    var milchig by remember { mutableStateOf(Aussehen.milchig(e)) }
    var stil by remember { mutableStateOf(e.getString("stil", "wabern")!!) }
    var randSchema by remember { mutableStateOf(e.getString("schema_rand", null)?.takeIf { it in Aussehen.SCHEMEN } ?: "blase") }
    // Jeder Stil merkt sich Dicke und Stärke selbst (wie RandView sie liest)
    fun dickeVon(s: String) = e.getInt("dicke_$s", e.getInt("dicke", RandDienst.DICKE)).toFloat()
    fun wellenVon(s: String) = e.getInt("wellen_$s", e.getInt("wellen", RandDienst.WELLEN)).toFloat()
    var dicke by remember { mutableFloatStateOf(dickeVon(stil)) }
    var wellen by remember { mutableFloatStateOf(wellenVon(stil)) }
    var wellenHoehe by remember { mutableIntStateOf(0) }  // Schlicht hat keine Wellen: Platz bleibt frei, die Seite springt nicht
    var beruehrt by remember { mutableStateOf(false) }  // Test „Berührt“: Tipp-Zeichen und 3…1 dauern 5 s
    LaunchedEffect(beruehrt) { if (beruehrt) { delay(5000); beruehrt = false } }

    // Echte Blase und Rand im gewählten Zustand; Tippen und Ziehen wirken wie bei einem Agenten
    val testFrage = stringResource(R.string.test_question)
    fun testen(z: String) {
        val finger = z == "beruehrt"  // Berührung außerhalb der Blase, während der Agent arbeitet
        c.startForegroundService(Intent(c, RandDienst::class.java).putExtra("zustand", if (finger) "arbeitet" else z).putExtra("test", true)
            .putExtra("blasentest", true).putExtra("fid", "test").putExtra("finger", finger)
            .putExtra("frage", if (z == "frage") testFrage else null))
        beruehrt = finger
    }
    val testbar = overlay && !agentDran
    LifecycleStartEffect(testbar) {
        if (testbar) testen("arbeitet")
        onStopOrDispose {
            // stopService statt startForegroundService: im Hintergrund (onStop) darf Android 12+ keinen FGS mehr starten
            if (RandDienst.blasentest && RandDienst.aktuell != null) c.stopService(Intent(c, RandDienst::class.java))
        }
    }

    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(zurueck) { Icon(Symbol.zurueck, stringResource(R.string.back)) }
            Text(stringResource(R.string.look), style = MaterialTheme.typography.titleLarge)
        }
        // Test-Leiste: steht fest über dem Rollbereich, damit man beim Einstellen jederzeit den Zustand wechseln kann
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp)) {
            Zeile(0, 1) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.test_bar))
                    Klein(stringResource(when {
                        agentDran -> R.string.test_blocked_agent
                        !overlay -> R.string.test_blocked_overlay
                        else -> R.string.test_bar_summary
                    }))
                    val gewaehlt = if (!blasenTest) null else if (beruehrt && zustand == "arbeitet") "beruehrt" else zustand
                    for (reihe in listOf(
                        listOf("arbeitet" to R.string.state_working, "gleich" to R.string.state_countdown, "liest" to R.string.state_reading, "beruehrt" to R.string.state_touched),
                        listOf("frage" to R.string.state_question, "halt" to R.string.state_pause, "fertig" to R.string.state_done),
                    )) {
                        Spacer(Modifier.height(8.dp))
                        Segmente(reihe, gewaehlt, testbar) { testen(it) }
                    }
                }
            }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Kopf(Symbol.blase, stringResource(R.string.bubble))
            val keks = design == "keks"
            val glas = design == "glas"
            val blasenZeilen = if (keks) 5 else 4 // Glas: Durchsicht statt Erscheinungsbild (es ist durchsichtig)
            var bn = 0
            Zeile(bn++, blasenZeilen) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.design))
                    Spacer(Modifier.height(8.dp))
                    Segmente(listOf("keks" to R.string.design_cookie, "kreis" to R.string.design_circle, "glas" to R.string.design_glass), design) {
                        design = it; schema = Aussehen.schema(e, it); e.edit().putString("blase_design", it).apply()
                    }
                    Spacer(Modifier.height(14.dp))
                    BlasenVorschau(design, schema, hell, zacken.roundToInt(), milchig)
                }
            }
            if (keks) Zeile(bn++, blasenZeilen) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.teeth, zacken.roundToInt()))
                    Regler(zacken, 5f..16f, 1f, stringResource(R.string.fewer), stringResource(R.string.more)) {
                        zacken = it.roundToInt().toFloat(); e.edit().putInt("zacken_keks", it.roundToInt()).apply()
                    }
                }
            }
            if (glas) Zeile(bn++, blasenZeilen) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.glass_mode))
                    Klein(stringResource(R.string.glass_mode_summary))
                    Spacer(Modifier.height(8.dp))
                    Segmente(listOf("milchig" to R.string.glass_frosted, "klar" to R.string.glass_clear), if (milchig) "milchig" else "klar") {
                        milchig = it == "milchig"; e.edit().putString("glas_modus", it).apply()
                    }
                }
            }
            Zeile(bn++, blasenZeilen) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.color_scheme))
                    Klein(stringResource(R.string.color_scheme_summary))
                    Spacer(Modifier.height(8.dp))
                    Schemen(Aussehen.DESIGNS.getValue(design), schema) {
                        schema = it; e.edit().putString("schema_$design", it).apply()
                    }
                }
            }
            if (!glas) Zeile(bn++, blasenZeilen) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.appearance))
                    Spacer(Modifier.height(8.dp))
                    Segmente(listOf("system" to R.string.appearance_system, "hell" to R.string.appearance_light, "dunkel" to R.string.appearance_dark), hell) {
                        hell = it; e.edit().putString("blase_hell", it).apply()
                    }
                }
            }
            Zeile(bn++, blasenZeilen) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.size))
                    Spacer(Modifier.height(8.dp))
                    Segmente(listOf("s" to R.string.size_small, "m" to R.string.size_medium, "l" to R.string.size_large), groesse) {
                        groesse = it; e.edit().putString("blase_groesse", it).apply()
                    }
                }
            }
            Kopf(Symbol.kreis, stringResource(R.string.edge))
            val shader = Build.VERSION.SDK_INT >= 33  // Stil und Wellen gibt es nur mit dem Shader, davor der einfache Strich
            val wellenZeile = shader && stil != "strich"  // der schlichte Strich hat keine Wellen
            val zeilen = 2 + (if (shader) 1 else 0) + (if (wellenZeile) 1 else 0)
            var nr = 0
            if (shader) Zeile(nr++, zeilen) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.style))
                    Spacer(Modifier.height(8.dp))
                    Segmente(listOf("wabern" to R.string.style_waves, "spikes" to R.string.style_spikes, "strich" to R.string.style_plain), stil) {
                        stil = it; dicke = dickeVon(it); wellen = wellenVon(it); e.edit().putString("stil", it).apply()
                    }
                }
            }
            Zeile(nr++, zeilen) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.color_scheme))
                    Spacer(Modifier.height(8.dp))
                    Schemen(listOf("blase") + Aussehen.DESIGNS.getValue(design), randSchema, wieBlase = schema) {
                        randSchema = it; e.edit().putString("schema_rand", it).apply()
                    }
                }
            }
            Zeile(nr++, zeilen) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.thickness, dicke.roundToInt()))
                    Regler(dicke, 2f..40f, 2f, stringResource(R.string.thinner), stringResource(R.string.thicker)) {
                        dicke = it; e.edit().putInt("dicke_$stil", it.roundToInt()).apply()
                    }
                }
            }
            if (wellenZeile) Box(Modifier.onSizeChanged { wellenHoehe = it.height }) { Zeile(nr++, zeilen) {
                Column(Modifier.weight(1f)) {
                    val spikes = stil == "spikes"
                    Text(stringResource(if (spikes) R.string.spikes else R.string.waves, wellen.roundToInt()))
                    Klein(stringResource(if (spikes) R.string.spikes_summary else R.string.waves_summary))
                    Regler(wellen, 0f..100f, 10f, stringResource(R.string.calmer), stringResource(R.string.stronger)) {
                        wellen = it; e.edit().putInt("wellen_$stil", it.roundToInt()).apply()
                    }
                }
            } } else if (shader) Spacer(Modifier.height(with(LocalDensity.current) { wellenHoehe.toDp() }))

            Spacer(Modifier.height(32.dp))
        }
    }
}

/** Verbundene Segmentknöpfe wie bei Essentials, einer davon gewählt. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Segmente(wahl: List<Pair<String, Int>>, gewaehlt: String?, enabled: Boolean = true, waehle: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        wahl.forEachIndexed { i, (wert, name) ->
            ToggleButton(
                checked = gewaehlt == wert,
                onCheckedChange = { waehle(wert) },
                enabled = enabled,
                modifier = Modifier.weight(1f),
                shapes = when (i) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    wahl.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
                // vier nebeneinander (Test-Leiste): weniger Rand, damit „Countdown“ in eine Zeile passt
                contentPadding = if (wahl.size > 3) PaddingValues(horizontal = 2.dp) else ButtonDefaults.ContentPadding,
            ) { Text(stringResource(name), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, fontSize = if (wahl.size > 3) 13.sp else TextUnit.Unspecified) }
        }
    }
}

/** Die Blase in den Zuständen arbeitet, Frage, Halt, liest, wie sie über anderen Apps erscheint. */
@Composable
private fun BlasenVorschau(design: String, schema: String, hell: String, zacken: Int, milchig: Boolean) {
    val unendlich = rememberInfiniteTransition()
    val lauf by unendlich.animateFloat(0f, 1f, infiniteRepeatable(tween(LAUF_MS, easing = LinearEasing)))
    val drehung by unendlich.animateFloat(0f, 360f, infiniteRepeatable(tween(8_000, easing = LinearEasing)))  // wie Blase.Knopf
    val istDunkel = dunkel(hell)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        for (z in listOf("arbeitet", "frage", "halt", "liest")) {
            BlasenBild(
                design, Color(Aussehen.farbe(schema, z)), istDunkel, z == "liest", 40.dp, zacken = zacken,
                lauf = { if (z == "arbeitet" && (design == "kreis" || design == "glas")) lauf else null }, milchig = milchig,
                drehung = { if (z == "arbeitet" && design == "keks") drehung else 0f },
            ) { tinte ->
                when (z) {
                    "frage" -> Text("?", color = tinte, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                    "halt" -> Zeichen(tinte, abspielen = true, groesse = 14.dp)
                    "liest" -> Auge(tinte, 16.dp)
                    else -> Zeichen(tinte, abspielen = false, groesse = 14.dp)
                }
            }
        }
    }
}

/** Die Farbschemas als Kacheln mit den Farben je Zustand, „blase“ zeigt die Farben von wieBlase. */
@Composable
private fun Schemen(wahl: List<String>, gewaehlt: String, wieBlase: String = gewaehlt, waehle: (String) -> Unit) {
    val s = MaterialTheme.colorScheme
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (k in wahl) {
            val an = k == gewaehlt
            Surface(
                { waehle(k) }, Modifier.weight(1f), shape = RoundedCornerShape(18.dp),
                color = if (an) s.secondaryContainer else s.surfaceContainer,
                border = if (an) BorderStroke(2.dp, s.primary) else null,
            ) {
                Column(Modifier.padding(vertical = 12.dp, horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        for (z in listOf("arbeitet", "frage", "halt", "fertig"))
                            Box(Modifier.size(12.dp).clip(RoundedCornerShape(6.dp)).background(Color(Aussehen.farbe(if (k == "blase") wieBlase else k, z))))
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(SCHEMA_NAMEN.getValue(k)), fontSize = 12.sp, maxLines = 1,
                        color = if (an) s.onSecondaryContainer else s.onSurfaceVariant)
                }
            }
        }
    }
}

private val SCHEMA_NAMEN = mapOf(
    "klassisch" to R.string.scheme_classic, "pastell" to R.string.scheme_pastel,
    "kraeftig" to R.string.scheme_bold, "blase" to R.string.scheme_like_bubble,
)

/** Dicker Regler mit − und + wie bei Essentials. fertig: nach dem Loslassen oder einem Schritt per Knopf. */
@Composable
private fun Regler(
    wert: Float, bereich: ClosedFloatingPointRange<Float>, schritt: Float, weniger: String, mehr: String,
    enabled: Boolean = true, fertig: () -> Unit = {}, setze: (Float) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton({ setze((wert - schritt).coerceIn(bereich)); fertig() }, enabled = enabled) { Icon(Symbol.minus, weniger) }
        Slider(wert, { setze(it) }, Modifier.weight(1f), enabled = enabled, valueRange = bereich, onValueChangeFinished = fertig)
        IconButton({ setze((wert + schritt).coerceIn(bereich)); fertig() }, enabled = enabled) { Icon(Symbol.plus, mehr) }
    }
}

/** Gerät als Strichzeichnung auf einer langsam drehenden Keks-Form, der Rand leuchtet in der Farbe des Zustands. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Held(zustand: String?, farbe: Color?) {
    val s = MaterialTheme.colorScheme
    val unendlich = rememberInfiniteTransition()
    val drehung by unendlich.animateFloat(0f, 360f, infiniteRepeatable(tween(40_000, easing = LinearEasing)))
    val puls by unendlich.animateFloat(1f, 0.3f, infiniteRepeatable(tween(1000), RepeatMode.Reverse))
    val rand by animateColorAsState(farbe ?: s.primary)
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

/** Kachel wie bei Essentials: kräftig = hier fehlt noch etwas, blass = erledigt oder optional; immer antippbar,
 *  um auch erteilte Berechtigungen oder Benachrichtigungskanäle in den Einstellungen anpassen zu können. */
@Composable
private fun Kachel(
    symbol: ImageVector, name: String, ok: Boolean, modifier: Modifier,
    status: String = stringResource(if (ok) R.string.granted else R.string.grant),
    hervorheben: Boolean = !ok,
    erteilen: () -> Unit,
) {
    val s = MaterialTheme.colorScheme
    Surface(
        onClick = erteilen, modifier = modifier.heightIn(min = 72.dp), shape = RoundedCornerShape(24.dp),
        color = if (hervorheben) s.primary else s.surfaceContainerHighest,
        contentColor = if (hervorheben) s.onPrimary else s.onSurface,
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(symbol, null)
            Column {
                Text(name, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(status, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
    val mond = pfad("mond", "M20 14.5A8 8 0 019.5 4a8 8 0 1010.5 10.5z")
    val glocke = pfad("glocke", "M6 9a6 6 0 0112 0c0 6 2 7 2 7H4s2-1 2-7M10 20a2 2 0 004 0")
    val lautsprecher = pfad("lautsprecher", "M4 9v6h4l5 4V5L8 9zM16 9a4 4 0 010 6M19 6a8 8 0 010 12")
    val mikro = pfad("mikro", "M12 3a3 3 0 013 3v6a3 3 0 01-6 0V6a3 3 0 013-3zM5 11a7 7 0 0014 0M12 18v3")
    val blase = pfad("blase", "M12 4a8 8 0 1 1 0 16a8 8 0 1 1 0-16zM9 9.5a3 3 0 0 1 3-2")
    val kreis = pfad("kreis", "M12 3a9 9 0 1 1 0 18a9 9 0 1 1 0-18zM12 8a4 4 0 1 1 0 8a4 4 0 1 1 0-8z")
    val haken = pfad("haken", "M5 12l5 5 9-10")
    val minus = pfad("minus", "M5 12h14")
    val plus = pfad("plus", "M5 12h14M12 5v14")
    val laden = pfad("laden", "M12 4v11M7 11l5 5 5-5M5 20h14")
    val uhr = pfad("uhr", "M12 3a9 9 0 1 1 0 18a9 9 0 1 1 0-18zM12 7v5l3 2")
    val liste = pfad("liste", "M9 6h11M9 12h11M9 18h11M4.5 6h.01M4.5 12h.01M4.5 18h.01")
    val zurueck = pfad("zurueck", "M15 5l-7 7 7 7")
    val weiter = pfad("weiter", "M9 5l7 7-7 7")
    val sanduhr = pfad("sanduhr", "M7 3h10M7 21h10M8 3c0 5 8 5 8 9s-8 4-8 9M16 3c0 5-8 5-8 9s8 4 8 9")
    val spielen = pfad("spielen", "M9 6l9 6-9 6z")
    val strich = pfad("strich", "M7 17L17 7")
    val frage = pfad("frage", "M9 9a3 3 0 1 1 4.2 2.7c-.7.4-1.2 1-1.2 1.8V14M12 18h.01")
    val hand = pfad("hand", "M12 3v4M5 9h14M12 9v5M9 21l3-7 3 7")
}
