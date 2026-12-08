package io.github.falkloewert.agentadb

import androidx.compose.ui.res.stringResource
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyCharacterMap
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.withFrameMillis
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.DpOffset
import androidx.core.graphics.ColorUtils
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlinx.coroutines.delay
import java.io.File
import java.util.function.Consumer
import java.util.function.IntSupplier
import kotlin.math.hypot

/** Schwebende Blase, solange ein Agent arbeitet (RandDienst mit fid). Stil wie die Island von sameerasw/essentials:
 *  Keks-Form in den Farben des Hintergrundbilds, zeigt den Zustand (5…1 im Countdown, dreht sich beim Arbeiten, „?“ bei
 *  einer Frage, violett im Halt). Tippen heißt „Ich brauch das Handy“: schreibt "<fid>:pause" nach files/antwort, wie der
 *  Knopf der Meldung, die adb-Hülle hält den Agenten beim nächsten Befehl an. Im Halt aufgeklappt: Anweisung
 *  (files/anweisung), „Weiter“ (<fid>:weiter), „Abbrechen“ (<fid>:stop), Einklappen (Halt bleibt).
 *  Anruf (auch Video- und Internet-Anrufe, AudioManager-Modus) und Bildschirm aus halten von selbst an, eingeklappt, damit
 *  der Anruf frei bleibt. Eingeklappt im Halt heißt ▶ direkt „Weiter“, das Feld öffnet nur der eigene Tipp des Nutzers auf die Blase.
 *  Tipps des Agenten (`input tap`: Geräte-ID -1, „Virtual“) halten nicht an.
 *  Finger des Nutzers anderswo (ACTION_OUTSIDE mit echter Geräte-ID; der Druck
 *  kommt bei fremden Fenstern als 0): Zeit nach files/finger, die adb-Hülle wartet bis 5 s danach und lässt den Agenten
 *  den Bildschirm prüfen. Die Blase zeigt 2 s ein Tipp-Zeichen, dann 3…1.
 *  Frage (agent-adb ask, Text per --es frage): Sprechblase mit Weiter, Brauch Handy, Abbrechen. Während einer
 *  Ansage wächst der Keks mit der Lautstärke (das Zeichen nicht) (Pegel aus der WAV-Datei, RandDienst.pegel).
 *  Fokus (Tastatur) nur, solange der Nutzer ins Textfeld tippt: sonst kämen Zurück-Taste und Eingaben der App darunter nicht an. */
class Blase(private val c: Context, private val melden: Consumer<String>) : LifecycleOwner, SavedStateRegistryOwner {
    @JvmField var fid: String? = null
    private val wm = c.getSystemService(WindowManager::class.java)
    private val audio = c.getSystemService(AudioManager::class.java)
    private val dp = c.resources.displayMetrics.density
    private var x = c.resources.displayMetrics.widthPixels - px(84)
    private var y = c.resources.displayMetrics.heightPixels / 3
    private var da = false

    // Compose-Zustand
    private var zustand by mutableStateOf("arbeitet")
    private var offen by mutableStateOf(false)
    private var grund by mutableStateOf<String?>(null) // warum angehalten, wenn nicht der Nutzer selbst
    private var fokussiert by mutableStateOf(false)
    private var gleichSeit by mutableStateOf(0L)
    private var fingerSeit by mutableStateOf(0L) // letzte Berührung des Nutzers außerhalb der Blase
    private var stimme by mutableStateOf<Pair<FloatArray, IntSupplier>?>(null) // Pegel je 40 ms, Abspielposition in ms
    @JvmField var frage: String? = null // Fragetext zum nächsten zeige("frage")
    @JvmField var wer: String? = null // „Thread-Titel · seit 18:02“ für die Pause-Karte
    @JvmField var zweck: String? = null // aus agent-adb start "<zweck>"
    @JvmField var link: String? = null // T3-Chat des Agenten (https://app.t3.codes/threads/…), sonst null
    private var frageText by mutableStateOf<String?>(null)
    private val halt get() = zustand == "halt"
    private var vorHalt by mutableStateOf("arbeitet") // Zustand, in den „Weiter“ zurückführt, und was die Pause-Karte sagt
    /** agent-adb hat im Halt einen Befehl versucht und meldet halt (RandDienst): der Agent wartet wirklich. */
    var wartet by mutableStateOf(false)
    private var gross by mutableStateOf(false) // Fenster bildschirmfüllend: aufgeklappt oder Zuklappen läuft noch
    private var anweisung by mutableStateOf("") // überlebt Einklappen durch Tippen daneben

    private val registry = LifecycleRegistry(this)
    private val gespeichert = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = gespeichert.savedStateRegistry

    private val p = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
    }
    private val view = Huelle(c)
    // Karte im eigenen bildschirmfüllenden Fenster: das der Blase bleibt klein und unbewegt, sonst spielt Android beim
    // Zurückwechseln eine Flug-Animation von oben links ab. Tippen daneben trifft dieses Fenster und klappt ein
    private val pk = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT,
    ).apply {
        softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
        windowAnimations = 0 // die Karte animiert selbst
    }
    private val karte = FrameLayout(c)
    private var karteDa = false

    private val anruf = AudioManager.OnModeChangedListener { pruefeAnruf() }

    init {
        gespeichert.performAttach()
        gespeichert.performRestore(null)
        registry.currentState = Lifecycle.State.RESUMED
        view.setViewTreeLifecycleOwner(this)
        view.setViewTreeSavedStateRegistryOwner(this)
        view.addView(ComposeView(c).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setContent { Thema { Inhalt() } }
        })
        karte.setViewTreeLifecycleOwner(this)
        karte.setViewTreeSavedStateRegistryOwner(this)
        karte.addView(ComposeView(c).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setContent { Thema { Karte() } }
        })
        view.vorher = Ziehen()
    }

    /** Zustand vom RandDienst (liest, arbeitet, gleich, frage, leerlauf, haengt, halt). */
    fun zeige(z: String) {
        if (z == "gleich" && zustand != "gleich") gleichSeit = SystemClock.elapsedRealtime()
        if (z != "halt") { grund = null; wartet = false }
        // leerlauf/haengt: der Agent arbeitet ohne Handy, „Weiter“ darf ihn nicht als arbeitend zeigen
        if (z == "halt" && !halt) vorHalt = if (zustand.matches(Regex("liest|leerlauf|haengt"))) zustand else "arbeitet"
        if (z == "halt" && !halt) offen = grund == null // Anruf: eingeklappt, sonst verdeckt das Feld den Anruf
        if (z == "frage") { frageText = frage; offen = frage != null }
        else {
            if (zustand == "frage") frageText = null
            if (z != "halt") offen = false // auch nach „Weiter“ im Halt einklappen, nicht nur nach einer Frage
        }
        frage = null
        zustand = z
        if (!offen) fokus(false)
        lage()
        if (Build.VERSION.SDK_INT >= 31 && !da) audio.addOnModeChangedListener(c.mainExecutor, anruf)
        if (!da) c.registerReceiver(aus, IntentFilter(Intent.ACTION_SCREEN_OFF))
        da = true
        pruefeAnruf()
    }

    /** Ansage läuft (RandDienst): Blase folgt dem Pegel an der Abspielposition, null = still. */
    fun spricht(pegel: FloatArray?, position: IntSupplier?) {
        stimme = if (pegel != null && position != null) pegel to position else null
    }

    fun weg() {
        if (!da) return
        if (Build.VERSION.SDK_INT >= 31) audio.removeOnModeChangedListener(anruf)
        c.unregisterReceiver(aus)
        wm.removeView(view)
        if (karteDa) wm.removeView(karte)
        karteDa = false
        da = false
        offen = false
        gross = false
        zustand = "arbeitet"
        frageText = null
    }

    private val aus = object : BroadcastReceiver() { // Power-Taste oder Bildschirm-Timeout: der Nutzer ist nicht dabei, also anhalten
        override fun onReceive(k: Context, i: Intent) = vonSelbst("Bildschirm aus")
    }

    private fun vonSelbst(warum: String) {
        if (halt || fid == null || zustand == "liest") return // beim Lesen darf der Nutzer das Handy weglegen oder telefonieren
        grund = warum
        if (schreibe("antwort", "$fid:pause")) melden.accept("halt")
    }

    private fun pruefeAnruf() {
        val m = audio.mode
        val telefoniert = m == AudioManager.MODE_RINGTONE || m == AudioManager.MODE_IN_CALL ||
            m == AudioManager.MODE_IN_COMMUNICATION || m == AudioManager.MODE_CALL_SCREENING
        if (telefoniert) vonSelbst("Anruf")
    }

    /** Blase an ihren Ort; aufgeklappt kommt das Kartenfenster dazu, weg erst nach dem Zuklappen (Karte). Die Karte animiert
     *  darin, statt dass ein Fenster je Frame Größe und Ort ändert (ruckelte). */
    private fun lage() {
        val t0 = SystemClock.uptimeMillis()
        if (offen) gross = true
        p.x = x; p.y = y
        if (da) wm.updateViewLayout(view, p) else wm.addView(view, p)
        if (gross && !karteDa) wm.addView(karte, pk) else if (!gross && karteDa) wm.removeView(karte)
        val wechsel = gross != karteDa || !da
        karteDa = gross
        if (wechsel) RandDienst.log("lage blase=${if (da) "da" else "neu"} karte=${if (gross) "da" else "weg"} offen=$offen dauer=${SystemClock.uptimeMillis() - t0}ms")
    }

    private fun fokus(an: Boolean) {
        fokussiert = an
        val jetzt = pk.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE == 0
        if (an == jetzt) return
        pk.flags = if (an) pk.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        else pk.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        if (karteDa) wm.updateViewLayout(karte, pk)
    }

    private fun schreibe(name: String, inhalt: String): Boolean { // erst .tmp, dann umbenennen: agent-adb liest nie halbe Dateien
        val dir = c.getExternalFilesDir(null) ?: return false
        if (fid == null) return false
        val tmp = File(dir, "$name.tmp")
        return try {
            tmp.writeText(inhalt)
            tmp.renameTo(File(dir, name))
        } catch (e: Exception) {
            false
        }
    }

    private fun weiter(): Boolean {
        if (!schreibe("antwort", "$fid:weiter")) return false
        fokus(false)
        // Zurück, wo er vor dem Halt war (Auge, Leerlauf, Hängt). Hat er inzwischen gewartet, macht er jetzt am Handy weiter.
        melden.accept(if (wartet && vorHalt != "liest") "arbeitet" else vorHalt)
        return true
    }

    private fun px(d: Int) = Math.round(d * dp)

    /** Eingeklappt: Ziehen verschiebt, Tippen hält an (oder klappt im Halt auf). Aufgeklappt bekommt Compose die Berührung. */
    private inner class Ziehen : (MotionEvent) -> Boolean {
        private var startX = 0f
        private var startY = 0f
        private var px0 = 0
        private var py0 = 0
        private var zieht = false
        private var agent = false

        override fun invoke(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                // Kommt einmal je Geste (erster Finger), auch beim Wischen nur am Anfang. Bei Halt, Frage und Lesen darf der Nutzer tippen
                RandDienst.log("finger daneben geraet=${e.deviceId}")
                if (e.deviceId != KeyCharacterMap.VIRTUAL_KEYBOARD && !halt && zustand != "frage" && zustand != "liest" && schreibe("finger", "${System.currentTimeMillis() / 1000.0}"))
                    fingerSeit = SystemClock.elapsedRealtime()
                return false // kein fokus(false): offen liegt das Kartenfenster über allem, Tipps aufs Textfeld kämen hier auch an
            }
            if (offen) return false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    agent = e.deviceId == KeyCharacterMap.VIRTUAL_KEYBOARD // von adb eingeschleust
                    RandDienst.log("tipp ab x=${e.rawX.toInt()} y=${e.rawY.toInt()} geraet=${e.deviceId} zustand=$zustand")
                    schreibe("beruehrung", "geraet=${e.deviceId} name=${e.device?.name?.replace(' ', '_') ?: "-"} druck=${e.pressure}\n")
                    startX = e.rawX; startY = e.rawY; px0 = p.x; py0 = p.y; zieht = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - startX
                    val dy = e.rawY - startY
                    if (agent || !zieht && hypot(dx, dy) < 10 * dp) return true
                    zieht = true
                    x = px0 + Math.round(dx); y = py0 + Math.round(dy)
                    p.x = x; p.y = y
                    wm.updateViewLayout(view, p)
                }
                MotionEvent.ACTION_UP -> {
                    // ponytail: ein Tipp des Agenten auf die Blase geht verloren, kommt nicht zur App darunter
                    RandDienst.log("tipp auf ${if (zieht) "gezogen" else if (agent && !halt) "agent" else "blase"}")
                    if (zieht || agent && !halt) return true
                    if (halt) weiter() // eingeklappt im Halt: ▶ heißt einfach weiter (nach Anruf, Bildschirm aus)
                    else if (frageText != null) { offen = true; lage() } // eingeklappte Frage wieder aufklappen
                    else if (schreibe("antwort", "$fid:pause")) melden.accept("halt")
                }
            }
            return true
        }
    }

    private fun zu() { RandDienst.log("zuklappen"); offen = false; fokus(false); lage() }

    @Composable
    private fun Inhalt() = Knopf()

    /** Kartenfenster: abgedunkelt, Karte wächst aus der Blase, Tippen daneben klappt ein. */
    @OptIn(ExperimentalAnimationApi::class)
    @Composable
    private fun Karte() {
        val auf = remember { MutableTransitionState(false) } // startet zu, sonst fehlt beim Hinzufügen die Animation
        auf.targetState = offen
        val t = rememberTransition(auf, label = "karte")
        LaunchedEffect(auf.isIdle, auf.currentState) {
            if (auf.isIdle) RandDienst.log("karte fertig offen=${auf.currentState}")
            if (auf.isIdle && !auf.currentState && !offen) { gross = false; lage() }
        }
        LaunchedEffect(offen) { withFrameMillis { }; RandDienst.log("karte erstes bild offen=$offen") } // Tipp bis Reaktion
        val dunkel by t.animateFloat(label = "dunkel") { if (it) 0.3f else 0f }
        val breite = c.resources.displayMetrics.widthPixels.toFloat()
        val herkunft = TransformOrigin(((x + px(42)) / breite).coerceIn(0f, 1f), 0f) // Karte wächst aus der Blase
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = dunkel)).pointerInput(Unit) { detectTapGestures { zu() } }) {
            t.AnimatedVisibility({ it }, Modifier.padding(top = 140.dp),
                enter = fadeIn() + scaleIn(initialScale = 0.6f, transformOrigin = herkunft),
                exit = fadeOut() + scaleOut(targetScale = 0.6f, transformOrigin = herkunft)) {
                val alsFrage = remember { frageText != null } // beim Zuklappen nach der Antwort nicht aufs Feld springen
                Box(Modifier.pointerInput(Unit) { detectTapGestures { } }) { if (alsFrage) Frage() else Feld() } // Tipp auf die Karte klappt nicht ein
            }
        }
    }

    /** Eingeklappt: Keks mit Zeichen für den Zustand. */
    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    @Composable
    private fun Knopf() {
        val s = MaterialTheme.colorScheme
        val unendlich = rememberInfiniteTransition(label = "dreh")
        val drehung by unendlich.animateFloat(0f, 360f, infiniteRepeatable(tween(8_000, easing = LinearEasing)), label = "dreh")
        val (hinter, zeichen) = when (zustand) {
            "halt" -> Color(0xFFB388FF) to Color(0xFF21005D)
            "frage" -> Color(0xFFFFB74D) to Color(0xFF3E2000) // fest orange, unterscheidbar vom violetten Halt
            "haengt" -> s.error to s.onError
            "liest" -> s.surfaceContainerHigh to s.outline // grau: Agent liest nur, der Nutzer darf weitermachen
            else -> s.surfaceContainerHigh to s.primary // wie die Karte
        }
        val farbe by animateColorAsState(hinter, label = "farbe")
        LaunchedEffect(zustand) { withFrameMillis { }; RandDienst.log("blase zeigt $zustand") }
        var rest by remember { mutableIntStateOf(5) }
        LaunchedEffect(zustand, gleichSeit) {
            while (zustand == "gleich") {
                rest = (5 - (SystemClock.elapsedRealtime() - gleichSeit) / 1000).toInt().coerceIn(1, 5)
                delay(200)
            }
        }
        // Nach einer Berührung des Nutzers: 2 s Tipp-Zeichen (springt beim Weitertippen nicht hin und her), dann 3…1, 0 = vorbei
        var finger by remember { mutableIntStateOf(0) }
        LaunchedEffect(fingerSeit) {
            while (fingerSeit > 0) {
                val ms = SystemClock.elapsedRealtime() - fingerSeit
                finger = if (ms < 2000) -1 else if (ms < 5000) (5 - ms / 1000).toInt() else 0
                if (finger == 0) break
                delay(100)
            }
        }
        var groesse by remember { mutableFloatStateOf(1f) }
        LaunchedEffect(stimme) {
            val (pegel, position) = stimme ?: run { groesse = 1f; return@LaunchedEffect }
            while (true) withFrameMillis {
                val ziel = 1f + 0.3f * pegel[(position.asInt / 40).coerceIn(0, pegel.size - 1)]
                groesse += (ziel - groesse) * 0.35f // geglättet, sonst zittert sie
            }
        }
        val keks = MaterialShapes.Cookie9Sided.toShape()
        val tippt = finger != 0 && zustand.matches(Regex("arbeitet|gleich|leerlauf|haengt"))
        // Rand: Blasenfarbe eine Stufe heller; den hellen Untergrund trägt der kräftige Schatten
        val hsl = FloatArray(3).also { ColorUtils.colorToHSL(farbe.toArgb(), it) }
        val rand = Color(ColorUtils.HSLToColor(hsl.also { it[2] = (it[2] + 0.16f).coerceAtMost(1f) }))
        Box(Modifier.padding(14.dp).size(56.dp), contentAlignment = Alignment.Center) { // 14 dp: Platz für den Schatten im Fenster
            val dreht = zustand == "arbeitet" || zustand == "gleich"
            // Nur der Keks wächst mit der Stimme, das Zeichen bleibt ruhig
            Box(Modifier.fillMaxSize().graphicsLayer { rotationZ = if (dreht) drehung else 0f; scaleX = groesse; scaleY = groesse
                    alpha = if (zustand == "liest") 0.7f else 1f }
                .dropShadow(keks, Shadow(7.dp, Color.Black, offset = DpOffset(0.dp, 4.dp), alpha = 0.55f))
                .dropShadow(keks, Shadow(7.dp, Color.Black, alpha = 0.35f))
                .clip(keks).background(farbe).border(3.dp, rand, keks))
            when {
                tippt && finger < 0 -> Tippen(zeichen)
                tippt -> Text("$finger", color = zeichen, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                zustand == "gleich" -> Text("$rest", color = zeichen, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                zustand == "frage" -> Text("?", color = zeichen, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                zustand == "halt" -> Zeichen(zeichen, abspielen = true)
                zustand == "liest" -> Auge(zeichen)
                else -> Zeichen(zeichen, abspielen = false)
            }
        }
    }

    /** Lese-Zeichen: Auge, der Agent schaut nur zu. */
    @Composable
    private fun Auge(farbe: Color) {
        Canvas(Modifier.size(22.dp)) {
            drawOval(farbe, Offset(0f, size.height * 0.22f), Size(size.width, size.height * 0.56f), style = Stroke(2.dp.toPx()))
            drawCircle(farbe, size.minDimension * 0.17f)
        }
    }

    /** Tipp-Zeichen: Punkt mit Ring, wie ein Finger auf dem Glas. */
    @Composable
    private fun Tippen(farbe: Color) {
        Canvas(Modifier.size(24.dp)) {
            drawCircle(farbe, size.minDimension * 0.2f)
            drawCircle(farbe.copy(alpha = 0.6f), size.minDimension * 0.42f, style = Stroke(2.dp.toPx()))
        }
    }

    /** Frage des Agenten als Sprechblase, Knöpfe wie in der Meldung von agent-adb ask. */
    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    @Composable
    private fun Frage() {
        val s = MaterialTheme.colorScheme
        fun antwort(a: String, z: String) {
            RandDienst.log("knopf frage $a text=${anweisung.isNotBlank()}")
            if (a == "ok" && anweisung.isNotBlank()) schreibe("anweisung", anweisung.trim()) // agent-adb ask gibt sie aus
            if (!schreibe("antwort", "$fid:$a")) return
            anweisung = ""
            offen = false
            melden.accept(z)
        }
        Surface(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), shape = RoundedCornerShape(32.dp),
            color = s.surfaceContainerHigh, shadowElevation = 6.dp,
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(40.dp).clip(MaterialShapes.Cookie9Sided.toShape()).background(Color(0xFFFFB74D)),
                        contentAlignment = Alignment.Center) { Text("?", color = Color(0xFF3E2000), fontSize = 20.sp, fontWeight = FontWeight.Bold) }
                    Text(stringResource(R.string.question_title), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    FilledTonalIconButton(onClick = { zu() }) {
                        Canvas(Modifier.size(14.dp)) { // Pfeil nach unten: einklappen, Frage bleibt
                            drawLine(s.onSecondaryContainer, Offset(0f, size.height * 0.3f), Offset(size.width / 2, size.height * 0.75f), 2.2f * density, StrokeCap.Round)
                            drawLine(s.onSecondaryContainer, Offset(size.width, size.height * 0.3f), Offset(size.width / 2, size.height * 0.75f), 2.2f * density, StrokeCap.Round)
                        }
                    }
                }
                Text(frageText ?: "", style = MaterialTheme.typography.bodyLarge)
                Eingabe(stringResource(R.string.answer_hint))
                val rand = PaddingValues(horizontal = 6.dp, vertical = 10.dp) // drei Knöpfe nebeneinander: „Abbrechen“ in einer Zeile
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { antwort("stop", "aus") }, Modifier.weight(1f), contentPadding = rand,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = s.error)) { Text(stringResource(R.string.cancel), maxLines = 1) }
                    OutlinedButton(onClick = { antwort("pause", "halt") }, Modifier.weight(1f), contentPadding = rand) { Text(stringResource(R.string.need_phone), maxLines = 1) }
                    Button(onClick = { antwort("ok", "arbeitet") }, Modifier.weight(1f), contentPadding = rand) {
                        Text(stringResource(if (anweisung.isBlank()) R.string.continue_ else R.string.send), maxLines = 1)
                    }
                }
            }
        }
    }

    /** Textfeld für die Anweisung des Nutzers (Halt) oder Antwort (Frage), beide landen in files/anweisung. */
    @Composable
    private fun Eingabe(platzhalter: String, fokusAnfrage: FocusRequester = remember { FocusRequester() }) {
        Box {
            OutlinedTextField(
                anweisung, { anweisung = it }, Modifier.fillMaxWidth().focusRequester(fokusAnfrage),
                placeholder = { Text(platzhalter) },
                shape = RoundedCornerShape(20.dp), maxLines = 4,
            )
            // Ohne Fokus ist das Fenster nicht fokussierbar: der erste Tipp schaltet die Tastatur frei
            if (!fokussiert) Box(Modifier.matchParentSize().clickable { fokus(true) })
        }
    }

    /** Pause (zwei Balken) oder Weiter (Dreieck), gezeichnet wie die Symbole in Start.kt. */
    @Composable
    private fun Zeichen(farbe: Color, abspielen: Boolean) {
        Canvas(Modifier.size(20.dp)) {
            if (abspielen) {
                val pfad = Path().apply {
                    moveTo(size.width * 0.22f, size.height * 0.1f)
                    lineTo(size.width * 0.9f, size.height * 0.5f)
                    lineTo(size.width * 0.22f, size.height * 0.9f)
                    close()
                }
                drawPath(pfad, farbe)
            } else {
                val b = size.width * 0.28f
                for (links in listOf(size.width * 0.14f, size.width * 0.58f))
                    drawRoundRect(farbe, Offset(links, size.height * 0.08f), Size(b, size.height * 0.84f), CornerRadius(b / 2))
            }
        }
    }

    /** Aufgeklappt im Halt: Karte wie bei Essentials. */
    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    @Composable
    private fun Feld() {
        val s = MaterialTheme.colorScheme
        val fokusAnfrage = remember { FocusRequester() }
        LaunchedEffect(fokussiert) { if (fokussiert) fokusAnfrage.requestFocus() }
        Surface(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), shape = RoundedCornerShape(32.dp),
            color = s.surfaceContainerHigh, shadowElevation = 6.dp,
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(40.dp).clip(MaterialShapes.Cookie9Sided.toShape()).background(Color(0xFFB388FF)),
                        contentAlignment = Alignment.Center) { Zeichen(Color(0xFF21005D), abspielen = false) }
                    Text(stringResource(R.string.paused_title), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    FilledTonalIconButton(onClick = { zu() }) {
                        Canvas(Modifier.size(14.dp)) { // Pfeil nach unten: einklappen
                            drawLine(s.onSecondaryContainer, Offset(0f, size.height * 0.3f), Offset(size.width / 2, size.height * 0.75f), 2.2f * density, StrokeCap.Round)
                            drawLine(s.onSecondaryContainer, Offset(size.width, size.height * 0.3f), Offset(size.width / 2, size.height * 0.75f), 2.2f * density, StrokeCap.Round)
                        }
                    }
                }
                wer?.let { a -> // wer arbeitet; mit Link öffnet Tippen seinen Chat in der T3-App
                    val l = link?.takeIf { it.startsWith("https://") }  // nur Web-Links, nichts anderes aus dem Intent öffnen
                    Column(if (l == null) Modifier else Modifier.clip(RoundedCornerShape(12.dp)).clickable {
                        RandDienst.log("knopf halt chat")
                        try {
                            c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(l)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            zu()
                        } catch (e: Exception) { RandDienst.log("chat geht nicht: $e") }
                    }) {
                        Text(if (l == null) a else "$a ↗", style = MaterialTheme.typography.titleSmall, color = if (l == null) s.onSurface else s.primary)
                        if (!zweck.isNullOrBlank()) Text(zweck!!, style = MaterialTheme.typography.bodyMedium, color = s.onSurfaceVariant)
                    }
                }
                val lage = when { // was der Agent gerade tut, sieht man nur hier: in der Blase bleibt Halt Halt
                    wartet -> R.string.pause_agent_waits
                    vorHalt == "leerlauf" -> R.string.pause_agent_elsewhere
                    vorHalt == "haengt" -> R.string.pause_agent_hung
                    else -> R.string.pause_agent_next
                }
                Text((when (grund) { "Anruf" -> stringResource(R.string.pause_reason_call); null -> ""; else -> stringResource(R.string.pause_reason_screen) }) +
                    stringResource(lage) + stringResource(R.string.pause_explain),
                    style = MaterialTheme.typography.bodyMedium, color = s.onSurfaceVariant)
                Eingabe(stringResource(R.string.instruction_hint), fokusAnfrage)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { RandDienst.log("knopf halt stop"); if (schreibe("antwort", "$fid:stop")) melden.accept("aus") },
                        modifier = Modifier.weight(1f), colors = ButtonDefaults.outlinedButtonColors(contentColor = s.error),
                    ) { Text(stringResource(R.string.cancel)) }
                    Button(onClick = {
                        RandDienst.log("knopf halt weiter text=${anweisung.isNotBlank()}")
                        if (anweisung.isNotBlank()) schreibe("anweisung", anweisung.trim())
                        if (weiter()) anweisung = ""
                    }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.continue_)) }
                }
            }
        }
    }
}

/** Farben aus dem Hintergrundbild wie in Start.kt, ohne die bildschirmfüllende Fläche. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Thema(inhalt: @Composable () -> Unit) {
    val dunkel = isSystemInDarkTheme()
    val c = LocalContext.current
    val farben = when {
        Build.VERSION.SDK_INT >= 31 -> if (dunkel) dynamicDarkColorScheme(c) else dynamicLightColorScheme(c)
        dunkel -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialExpressiveTheme(colorScheme = farben, motionScheme = MotionScheme.expressive(), content = inhalt)
}

/** Fenster-Wurzel: sieht jede Berührung vor Compose (Geräte-ID, Ziehen, ACTION_OUTSIDE). vorher true: verbraucht. */
private class Huelle(c: Context) : FrameLayout(c) {
    var vorher: ((MotionEvent) -> Boolean)? = null
    override fun dispatchTouchEvent(e: MotionEvent) = vorher?.invoke(e) == true || super.dispatchTouchEvent(e)
}
