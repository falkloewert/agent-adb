package io.github.falkloewert.agentadb

import androidx.compose.ui.res.stringResource
import android.app.Dialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.animation.ValueAnimator
import android.view.animation.DecelerateInterpolator
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.ContextThemeWrapper
import android.view.View
import android.graphics.Rect
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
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
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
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
import kotlin.math.atan2
import kotlin.math.hypot

/** Schwebende Blase, solange ein Agent arbeitet (RandDienst mit fid). Stil wie die Island von sameerasw/essentials:
 *  Design, Farbschema, Erscheinungsbild und Größe aus den Einstellungen (Aussehen.kt), zeigt den Zustand (5…1 im Countdown,
 *  beim Arbeiten dreht sich der Keks bzw. läuft ein Bogen um den Kreis, „?“ bei einer Frage, „!“ wenn er hängt, violett im
 *  Halt, dazu leert sich die Kante mit der Restzeit). Loslassen nahe am Rand dockt an, über den Rand hinaus wird sie zur halben
 *  Pille (bei Frage und Halt kommt sie ganz heraus). Tippen heißt „Ich brauch das Gerät“: schreibt "<fid>:pause" nach files/antwort, wie der
 *  Knopf der Meldung, die adb-Hülle hält den Agenten beim nächsten Befehl an. Im Halt aufgeklappt: Nachricht
 *  (files/anweisung), Auswahl Fortsetzen/Stoppen und ein Knopf, der sie mit der Nachricht schickt (<fid>:weiter bzw.
 *  <fid>:stop), Einklappen (Halt bleibt, dazu die Meldung „Agent pausiert · noch n min“). Nach 10 min Halt stoppt die
 *  Blase den Agenten selbst (<fid>:stop).
 *  Anruf (auch Video- und Internet-Anrufe, AudioManager-Modus) und Bildschirm aus halten von selbst an, eingeklappt, damit
 *  der Anruf frei bleibt. Eingeklappt im Halt heißt ▶ direkt „Weiter“, das Feld öffnet nur der eigene Tipp des Nutzers auf die Blase.
 *  Tipps des Agenten (`input tap` und Gesten der Bedienungshilfe: Geräte-ID -1, „Virtual“) halten nicht an.
 *  Finger des Nutzers anderswo (ACTION_OUTSIDE mit echter Geräte-ID; der Druck
 *  kommt bei fremden Fenstern als 0): Zeit nach files/finger, die adb-Hülle wartet bis 5 s danach und lässt den Agenten
 *  den Bildschirm prüfen. Die Blase zeigt 2 s ein Tipp-Zeichen, dann 3…1.
 *  Frage (agent-adb ask, Text per --es frage): Sprechblase mit Weiter, Brauch Gerät, Agent stoppen. Während einer
 *  Ansage wächst der Keks mit der Lautstärke (das Zeichen nicht) (Pegel aus der WAV-Datei, RandDienst.pegel).
 *  Fokus (Tastatur) nur, solange der Nutzer ins Textfeld tippt: sonst kämen Zurück-Taste und Eingaben der App darunter nicht an. */
class Blase(private val c: Context, private val melden: Consumer<String>) : LifecycleOwner, SavedStateRegistryOwner {
    @JvmField var fid: String? = null
    // Blase über der Bedienungshilfe, wenn sie an ist: dann auch in den Einstellungen sichtbar (Bedienhilfe.ebene).
    // ponytail: Karte und Glas-Unterlage bleiben App-Overlays (über einem Bedienungshilfe-Overlay läge die Tastatur darunter),
    // in den Einstellungen fehlen sie also; Halt und Frage gehen dort über die Meldung. Nachbessern, wenn das stört.
    private val ebene = Bedienhilfe.ebene(c)
    private val wm = ebene.getSystemService(WindowManager::class.java)
    private val audio = c.getSystemService(AudioManager::class.java)
    private val dp = c.resources.displayMetrics.density
    private var x = c.resources.displayMetrics.widthPixels - px(Aussehen.groesse(c.getSharedPreferences("einstellungen", Context.MODE_PRIVATE)) + 2 * RAND)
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
    private var versteckt by mutableStateOf(0) // -1/1: als halbe Pille am linken/rechten Rand, 0 = ganz
    private val halb get() = if (zustand == "frage" || halt) 0 else versteckt // Frage und Halt kommen ganz heraus

    // Aussehen (Einstellungen „einstellungen“, Aussehen.kt): ändert sich sofort, auch mitten im Lauf
    private val ein = c.getSharedPreferences("einstellungen", Context.MODE_PRIVATE)
    private var design by mutableStateOf(Aussehen.design(ein))
    private var schema by mutableStateOf(Aussehen.schema(ein))
    private var hell by mutableStateOf(Aussehen.hell(ein))
    private var groesse by mutableIntStateOf(Aussehen.groesse(ein))
    private var zacken by mutableIntStateOf(Aussehen.zacken(ein))
    private var milchig by mutableStateOf(Aussehen.milchig(ein))
    private val neu = SharedPreferences.OnSharedPreferenceChangeListener { e, _ -> // Feld: Android hält den Hörer nur schwach
        val vorher = design to milchig
        design = Aussehen.design(e); schema = Aussehen.schema(e); hell = Aussehen.hell(e); zacken = Aussehen.zacken(e); milchig = Aussehen.milchig(e)
        if (groesse != Aussehen.groesse(e)) {
            val rechts = x >= c.resources.displayMetrics.widthPixels - breite() // rechts angedockt: bleibt am Rand
            groesse = Aussehen.groesse(e)
            if (rechts) x = c.resources.displayMetrics.widthPixels - breite()
            if (da) lage()
        } else if (da && vorher != (design to milchig)) lage() // Glas an oder aus, Unschärfe nachführen
    }

    // Glas: Den Bildschirm hinter der Blase darf ein Overlay nicht lesen, das System kann ihn aber hinter einem eigenen Fenster
    // weichzeichnen (Window.setBackgroundBlurRadius, ab Android 12, nur über ein Window, darum ein Dialog). Diese Unterlage
    // liegt unter der Blase, so groß wie ihr Kreis, nimmt keine Berührung an und folgt ihr. Als halbe Pille ragt sie über den
    // Rand (FLAG_LAYOUT_NO_LIMITS), sichtbar bleibt der Teil im Bild. Akkusparmodus und manche Geräte schalten Unschärfe ab:
    // dann zeichnet das Glas Milchglas (weich = false), die Unterlage bleibt mit Radius 0. Angelegt wird sie nur vor der Blase
    // oder, solange weder die Karte offen ist noch gezogen wird: sonst müsste die Blase neu hinzu und läge über der Karte bzw.
    // verlöre den Finger.
    private var weich by mutableStateOf(Build.VERSION.SDK_INT >= 31 && wm.isCrossWindowBlurEnabled)
    private val weichHoerer = Consumer<Boolean> { weich = it; if (da) lage() }
    private var unterlage: Dialog?
        get() = Companion.unterlage
        set(d) { Companion.unterlage = d }
    private var unterlageRadius = -1
    // Licht des Glases kommt von einer festen Stelle der Welt: neigt man das Handy, wandern die Lichter auf der Kante (wie bei
    // Apple). Schwerkraft-Sensor nur, solange Glas zu sehen ist; flach auf dem Tisch bleibt das Licht oben links
    private var neigung by mutableFloatStateOf(0f)
    private var gedrueckt by mutableStateOf(false) // Finger auf der Blase: Glas leuchtet auf
    private val sensoren = c.getSystemService(SensorManager::class.java)
    private val schwerkraft = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            val (gx, gy) = e.values
            val ziel = if (hypot(gx, gy) < 3f) 0f else (Math.toDegrees(atan2(gx, gy).toDouble()).toFloat()).coerceIn(-70f, 70f)
            neigung += (ziel - neigung) * 0.2f // geglättet, sonst zittert das Licht
        }
        override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    }
    private var lichtAn = false
    private fun lichtFolgt(an: Boolean) {
        if (an == lichtAn) return
        val g = sensoren?.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: return
        lichtAn = an
        if (an) sensoren.registerListener(schwerkraft, g, SensorManager.SENSOR_DELAY_UI) else { sensoren.unregisterListener(schwerkraft); neigung = 0f }
    }
    private var stoppen by mutableStateOf(false) // Auswahl in der Pause-Karte: Stoppen statt Fortsetzen
    private val uhr = Handler(Looper.getMainLooper())
    private var haltSeit = 0L // elapsedRealtime, Beginn des Halts
    private var gemeldet = false // die Meldung „Agent pausiert“ steht
    private val tick = object : Runnable { // jede Minute: Meldung nachführen, nach PAUSE_MAX stoppen
        override fun run() {
            if (!halt) return
            val rest = restMin()
            if (rest <= 0) { if (!ablauf()) uhr.postDelayed(this, 10_000); return } // Speicher nicht bereit: gleich nochmal
            if (gemeldet) Meldung.pause(c, fid, rest, Meldung.NACHFUEHREN)
            uhr.postDelayed(this, 60_000 - (SystemClock.elapsedRealtime() - haltSeit) % 60_000)
        }
    }

    private val registry = LifecycleRegistry(this)
    private val gespeichert = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = gespeichert.savedStateRegistry

    private val p = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        Bedienhilfe.typ(ebene),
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

    /** Berührung außerhalb der Blase: Test aus den Einstellungen oder der Finger liegt noch (adb-Hülle, --ez finger true). */
    fun beruehrt() { fingerSeit = SystemClock.elapsedRealtime() }

    /** Zustand vom RandDienst (liest, arbeitet, gleich, frage, leerlauf, haengt, halt). */
    fun zeige(z: String) {
        if (z == "gleich" && zustand != "gleich") gleichSeit = SystemClock.elapsedRealtime()
        if (z != "halt") { grund = null; wartet = false }
        // leerlauf/haengt: der Agent arbeitet ohne Gerät, „Weiter“ darf ihn nicht als arbeitend zeigen
        if (z == "halt" && !halt) vorHalt = if (zustand.matches(Regex("liest|leerlauf|haengt"))) zustand else "arbeitet"
        // Anruf: eingeklappt, sonst verdeckt das Feld den Anruf. Aus der Frage („Brauch Gerät“): eingeklappt, der Nutzer will das Gerät
        if (z == "halt" && !halt) offen = grund == null && zustand != "frage"
        if (z == "halt" && !halt) haltBeginnt(meldenLeise = !offen)
        if (z != "halt") haltEndet()
        if (z == "frage") { frageText = frage; offen = frage != null }
        else {
            if (zustand == "frage") frageText = null
            if (z != "halt") offen = false // auch nach „Weiter“ im Halt einklappen, nicht nur nach einer Frage
        }
        frage = null
        zustand = z
        if (!offen) fokus(false)
        if (!da) neu.onSharedPreferenceChanged(ein, null) // seit weg() kann sich das Aussehen geändert haben
        lage()
        if (Build.VERSION.SDK_INT >= 31 && !da) audio.addOnModeChangedListener(c.mainExecutor, anruf)
        if (Build.VERSION.SDK_INT >= 31 && !da) wm.addCrossWindowBlurEnabledListener(c.mainExecutor, weichHoerer)
        if (!da) c.registerReceiver(aus, IntentFilter(Intent.ACTION_SCREEN_OFF))
        if (!da) ein.registerOnSharedPreferenceChangeListener(neu)
        da = true
        pruefeAnruf()
    }

    /** Ansage läuft (RandDienst): Blase folgt dem Pegel an der Abspielposition, null = still. */
    fun spricht(pegel: FloatArray?, position: IntSupplier?) {
        stimme = if (pegel != null && position != null) pegel to position else null
    }

    fun weg() {
        haltEndet()
        if (unterlage != null) RandDienst.log("unterlage weg")
        lichtFolgt(false)
        unterlage?.dismiss(); unterlage = null // auch ohne da: blieb sonst als weicher Fleck auf dem Bildschirm stehen
        if (!da) return
        if (Build.VERSION.SDK_INT >= 31) audio.removeOnModeChangedListener(anruf)
        if (Build.VERSION.SDK_INT >= 31) wm.removeCrossWindowBlurEnabledListener(weichHoerer)
        c.unregisterReceiver(aus)
        ein.unregisterOnSharedPreferenceChangeListener(neu)
        andocken?.cancel()
        wm.removeView(view)
        if (karteDa) wm.removeView(karte)
        karteDa = false
        fokus(false) // sonst ist die Karte der nächsten Sitzung sofort fokussierbar und nimmt der App darunter Tastatur und Zwischenablage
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
        if (halt || fid == null || zustand == "liest") return // beim Lesen darf der Nutzer das Gerät weglegen oder telefonieren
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
        fenster()
        unterlegen()
        if (da) wm.updateViewLayout(view, p) else wm.addView(view, p)
        if (gross && !karteDa) wm.addView(karte, pk) else if (!gross && karteDa) wm.removeView(karte)
        val wechsel = gross != karteDa || !da
        karteDa = gross
        if (wechsel) RandDienst.log("lage blase=${if (da) "da" else "neu"} karte=${if (gross) "da" else "weg"} offen=$offen dauer=${SystemClock.uptimeMillis() - t0}ms")
    }

    /** Fensterbreite der ganzen Blase: Größe plus 20 dp Schattenrand je Seite (Knopf), reicht auch, wenn sie beim Sprechen wächst. */
    private fun breite() = px(groesse + 2 * RAND)

    /** Lage aus x, y und halb. Halbe Pille rechts hängt am rechten Rand (Gravity END): wechselt die Breite, bleibt sie dort. */
    private fun fenster() {
        val h = halb
        p.gravity = Gravity.TOP or if (h > 0) Gravity.END else Gravity.START
        p.x = if (h != 0) 0 else when (versteckt) { // versteckt, aber gerade ganz heraus: an derselben Seite
            1 -> c.resources.displayMetrics.widthPixels - breite()
            -1 -> 0
            else -> x
        }
        p.y = y
    }

    /** Unschärfe-Unterlage fürs Glas an die Lage der Blase (siehe weich); neu angelegt kommt sie unter die Blase. */
    private fun unterlegen(neuDarf: Boolean = !gross) {
        lichtFolgt(design == "glas") // auch ohne Unschärfe (Milchglas)
        if (Build.VERSION.SDK_INT < 31 || design != "glas") { unterlage?.dismiss(); unterlage = null; return }
        if (unterlage == null && da && !neuDarf) return
        val g = px(groesse)
        val w = c.resources.displayMetrics.widthPixels
        val pille = Math.round(groesse * 0.6f * dp) // Breite der halben Pille, ihr Kreis steckt zum Teil im Rand
        // Ganz: wie das System das Blasenfenster in den Bildschirm schiebt (es hat kein FLAG_LAYOUT_NO_LIMITS)
        val mitte = when (halb) { 1 -> w - pille + g / 2; -1 -> pille - g / 2; else -> p.x.coerceIn(0, w - breite()) + px(RAND) + g / 2 }
        val oben = p.y.coerceIn(0, maxOf(0, c.resources.displayMetrics.heightPixels - breite())) + px(RAND)
        val d = unterlage ?: Dialog(ContextThemeWrapper(c, android.R.style.Theme_Translucent_NoTitleBar)).apply {
            setContentView(View(context))
            setCancelable(false)
            window!!.apply {
                setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
                // die Form der Unschärfe kommt aus dem Hintergrund (Ecken der Umrisslinie): ein Kreis, fast durchsichtig
                setBackgroundDrawable(GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x01FFFFFF) })
                clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
                setWindowAnimations(0)
            }
            unterlageRadius = -1
        }
        val f = d.window!!
        f.attributes = f.attributes.apply {
            gravity = Gravity.TOP or Gravity.START; width = g; height = g; x = mitte - g / 2; y = oben
            // dieselben Koordinaten wie das Blasenfenster: der Dialog zählt sonst ab Oberkante Bildschirm statt Statusleiste
            fitInsetsTypes = p.fitInsetsTypes; fitInsetsSides = p.fitInsetsSides
            flags = flags and (WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_INSET_DECOR).inv()
        }
        val radius = if (weich) Math.round(Aussehen.unschaerfe(milchig) * dp) else 0
        if (radius != unterlageRadius) { f.setBackgroundBlurRadius(radius); unterlageRadius = radius }
        if (unterlage == null) {
            unterlage = d
            d.show()
            RandDienst.log("unterlage neu")
            if (da) { wm.removeView(view); wm.addView(view, p) } // die Blase muss über ihr liegen
        }
    }

    private var andocken: ValueAnimator? = null

    /** Nach dem Ziehen: als halbe Pille (schon beim Ziehen entschieden) bleibt sie am Rand, sonst zieht sie ein Magnet an den
     *  nächsten Rand, ganz sichtbar (gleitet hin, Höhe bleibt). x darf beim Ziehen über den Bildschirm hinaus gehen. */
    private fun loslassen() {
        val w = c.resources.displayMetrics.widthPixels
        y = y.coerceIn(0, c.resources.displayMetrics.heightPixels - breite())
        val ziel = if (versteckt < 0 || versteckt == 0 && x + breite() / 2 < w / 2) 0 else w - breite()
        if (versteckt != 0) { x = ziel; RandDienst.log("blase halb ${if (versteckt < 0) "links" else "rechts"}"); lage(); return }
        andocken = ValueAnimator.ofInt(x, ziel).apply {
            duration = 220
            interpolator = DecelerateInterpolator()
            addUpdateListener { x = it.animatedValue as Int; if (da) lage() }
            start()
        }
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
        nachHalt()
        return true
    }

    /** Zurück, wo er vor dem Halt war (Auge, Leerlauf, Hängt). Hat er inzwischen gewartet, macht er jetzt am Gerät weiter. */
    private fun nachHalt() {
        fokus(false)
        melden.accept(if (wartet && vorHalt != "liest") "arbeitet" else vorHalt)
    }

    /** Stoppen aus der Karte oder nach Ablauf: die Nachricht im Feld geht mit, agent-adb gibt sie aus. */
    private fun stop(grund: String = "aus"): Boolean {
        if (anweisung.isNotBlank()) schreibe("anweisung", anweisung.trim())
        if (!schreibe("antwort", "$fid:stop")) return false
        anweisung = ""
        melden.accept(grund)
        return true
    }

    /** Längste Pause; im Test 20 s, damit man den Ablauf sieht. */
    private val pauseMax get() = if (RandDienst.blasentest) 20_000L else PAUSE_MAX
    private fun restMin() = ((pauseMax - (SystemClock.elapsedRealtime() - haltSeit) + 59_999) / 60_000).toInt()

    private fun haltBeginnt(meldenLeise: Boolean) {
        aktiv = this
        haltSeit = SystemClock.elapsedRealtime()
        stoppen = false
        uhr.removeCallbacks(tick)
        uhr.postDelayed(tick, minOf(60_000, pauseMax))
        if (meldenLeise) { Meldung.pause(c, fid, restMin(), Meldung.LEISE); gemeldet = true } // Anruf, Bildschirm aus: nur in die Leiste
    }

    private fun haltEndet() {
        uhr.removeCallbacks(tick)
        if (gemeldet) Meldung.weg(c)
        gemeldet = false
        if (aktiv === this) aktiv = null
    }

    // ponytail: agent-adb hört nur „stop“, nicht warum; die Ablauf-Grenze steht in seiner Hilfe, nachbessern, wenn der Agent nachfragt
    // RandDienst meldet still, warum die Blase weg ist: der Nutzer war ja nicht da und will nicht gestört werden
    private fun ablauf(): Boolean { RandDienst.log("halt abgelaufen"); return stop("abgelaufen") }

    /** Knopf der Meldung „Agent pausiert“ (Antwort.java hat files/antwort schon geschrieben). */
    private fun ausMeldung(a: String) {
        if (!halt || fid == null) return
        RandDienst.log("meldung knopf $a")
        if (a != "$fid:weiter" && a != "$fid:stop") return
        if (anweisung.isNotBlank() && schreibe("anweisung", anweisung.trim())) anweisung = "" // auch hier geht der Text mit
        if (a == "$fid:weiter") nachHalt() else melden.accept("aus")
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
        private var magnet = false // die Berührung hat das Gleiten an den Rand unterbrochen

        override fun invoke(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                // Kommt einmal je Geste (erster Finger), auch beim Wischen nur am Anfang. Bei Halt, Frage und Lesen darf der Nutzer tippen.
                // Im Test zählt das Einstellen in der App nicht, sonst verdeckt das Tipp-Zeichen den gewählten Zustand
                RandDienst.log("finger daneben geraet=${e.deviceId}")
                if (e.deviceId != KeyCharacterMap.VIRTUAL_KEYBOARD && !RandDienst.blasentest && !halt && zustand != "frage" && zustand != "liest" && schreibe("finger", "${System.currentTimeMillis() / 1000.0}"))
                    fingerSeit = SystemClock.elapsedRealtime()
                return false // kein fokus(false): offen liegt das Kartenfenster über allem, Tipps aufs Textfeld kämen hier auch an
            }
            if (offen) return false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    agent = e.deviceId == KeyCharacterMap.VIRTUAL_KEYBOARD // von adb eingeschleust, auch Gesten der Bedienungshilfe
                    gedrueckt = !agent
                    RandDienst.log("tipp ab x=${e.rawX.toInt()} y=${e.rawY.toInt()} geraet=${e.deviceId} zustand=$zustand")
                    schreibe("beruehrung", "geraet=${e.deviceId} name=${e.device?.name?.replace(' ', '_') ?: "-"} druck=${e.pressure}\n")
                    magnet = andocken?.isRunning == true
                    andocken?.cancel()
                    // Halbe Pille: gedacht steckt die Blase ein Stück im Rand, ein Viertel nach innen gezogen ist sie ganz. Im Halt
                    // oder bei einer Frage ist sie ganz sichtbar am Rand: dort beginnt das Ziehen ohne Totzone
                    val w = c.resources.displayMetrics.widthPixels
                    val g4 = if (halb != 0) px(groesse) / 4 else 0
                    px0 = when (versteckt) { 1 -> w - breite() + g4; -1 -> -g4; else -> x }
                    startX = e.rawX; startY = e.rawY; py0 = y; zieht = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - startX
                    val dy = e.rawY - startY
                    if (agent || !zieht && hypot(dx, dy) < 10 * dp) return true
                    if (!zieht && halb == 0) versteckt = 0 // im Halt ganz heraus: jedes Ziehen löst sie
                    zieht = true
                    x = px0 + Math.round(dx)
                    y = py0 + Math.round(dy)
                    // Schon beim Ziehen zeigen, was beim Loslassen passiert: über den Rand hinaus wird sie zur halben Pille, zurück
                    // ganz im Bild wieder ganz. Der Abstand dazwischen verhindert Flackern; entlang des Rands bleibt sie halb
                    val w = c.resources.displayMetrics.widthPixels
                    val links = x + px(RAND)
                    val rechts = x + breite() - px(RAND)
                    val g4 = px(groesse) / 4
                    val vorher = versteckt
                    versteckt = when {
                        versteckt == 0 && links < -g4 -> -1
                        versteckt == 0 && rechts > w + g4 -> 1
                        versteckt < 0 && x >= 0 || versteckt > 0 && x <= w - breite() -> 0 // genau an der Ruhelage am Rand: kein Sprung
                        else -> versteckt
                    }
                    if (versteckt != vorher) RandDienst.log("blase ${if (versteckt == 0) "ganz" else "halb"} beim ziehen")
                    fenster()
                    wm.updateViewLayout(view, p)
                    unterlegen(neuDarf = false)
                }
                MotionEvent.ACTION_CANCEL -> { gedrueckt = false; if (zieht || magnet) { zieht = false; loslassen() } } // Systemgeste: nicht jenseits des Rands liegen lassen
                MotionEvent.ACTION_UP -> {
                    gedrueckt = false
                    // ponytail: ein Tipp des Agenten auf die Blase geht verloren, kommt nicht zur App darunter
                    RandDienst.log("tipp auf ${if (zieht) "gezogen" else if (agent && !halt) "agent" else "blase"}")
                    if (zieht) { loslassen(); return true }
                    if (magnet) loslassen() // Tipp mitten im Gleiten: trotzdem an den Rand
                    if (agent && !halt) return true
                    if (halt) weiter() // eingeklappt im Halt: ▶ heißt einfach weiter (nach Anruf, Bildschirm aus)
                    else if (frageText != null) { offen = true; lage() } // eingeklappte Frage wieder aufklappen
                    else if (schreibe("antwort", "$fid:pause")) melden.accept("halt")
                }
            }
            return true
        }
    }

    private fun zu() {
        RandDienst.log("zuklappen")
        offen = false; fokus(false); lage()
        if (halt) { Meldung.pause(c, fid, restMin(), Meldung.LAUT); gemeldet = true } // klappt oben auf: Pause hält, Restzeit
    }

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
        val bild = c.resources.displayMetrics.widthPixels.toFloat()
        val links = when (versteckt) { 1 -> bild - breite(); -1 -> 0f; else -> x.toFloat() } // auch beim Zuklappen, wenn sie schon wieder halb ist
        val herkunft = TransformOrigin(((links + breite() / 2f) / bild).coerceIn(0f, 1f), 0f) // Karte wächst aus der Blase
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = dunkel)).pointerInput(Unit) { detectTapGestures { zu() } }) {
            t.AnimatedVisibility({ it }, Modifier.padding(top = 140.dp),
                enter = fadeIn() + scaleIn(initialScale = 0.6f, transformOrigin = herkunft),
                exit = fadeOut() + scaleOut(targetScale = 0.6f, transformOrigin = herkunft)) {
                val alsFrage = remember { frageText != null } // beim Zuklappen nach der Antwort nicht aufs Feld springen
                Box(Modifier.pointerInput(Unit) { detectTapGestures { } }) { if (alsFrage) Frage() else Feld() } // Tipp auf die Karte klappt nicht ein
            }
        }
    }

    /** Eingeklappt: Blase im gewählten Design (Aussehen.kt) mit Zeichen für den Zustand. */
    @Composable
    private fun Knopf() {
        val unendlich = rememberInfiniteTransition(label = "dreh")
        val drehung by unendlich.animateFloat(0f, 360f, infiniteRepeatable(tween(8_000, easing = LinearEasing)), label = "dreh")
        val lauf by unendlich.animateFloat(0f, 1f, infiniteRepeatable(tween(LAUF_MS, easing = LinearEasing)), label = "lauf")
        val farbe by animateColorAsState(Color(Aussehen.farbe(schema, zustand)), label = "farbe") // wie der Rand
        LaunchedEffect(zustand) { withFrameMillis { }; RandDienst.log("blase zeigt $zustand") }
        var rest by remember { mutableIntStateOf(5) }
        var fuell by remember { mutableFloatStateOf(0f) } // Countdown füllt die Kante
        LaunchedEffect(zustand, gleichSeit) {
            while (zustand == "gleich") {
                val ms = SystemClock.elapsedRealtime() - gleichSeit
                rest = (5 - ms / 1000).toInt().coerceIn(1, 5)
                fuell = (ms / 5000f).coerceIn(0f, 1f)
                if (ms < 5000) withFrameMillis { } else delay(200)
            }
        }
        // Restzeit im Halt leert die Kante (von oben im Uhrzeigersinn, beim Keks entlang der Zacken). Bei 10 min wandert das Ende
        // nur 0,3 dp je Sekunde: einmal je Sekunde neu zeichnen reicht. Im Test (20 s) flüssig, sonst springt sie sichtbar
        var haltRest by remember { mutableFloatStateOf(1f) }
        LaunchedEffect(zustand) {
            while (zustand == "halt") {
                haltRest = (1f - (SystemClock.elapsedRealtime() - haltSeit) / pauseMax.toFloat()).coerceIn(0f, 1f)
                if (RandDienst.blasentest) withFrameMillis { } else delay(1000)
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
        var wachsen by remember { mutableFloatStateOf(1f) }
        LaunchedEffect(stimme) {
            val (pegel, position) = stimme ?: run { wachsen = 1f; return@LaunchedEffect }
            while (true) withFrameMillis {
                val ziel = 1f + 0.3f * pegel[(position.asInt / 40).coerceIn(0, pegel.size - 1)]
                wachsen += (ziel - wachsen) * 0.35f // geglättet, sonst zittert sie
            }
        }
        val tippt = finger != 0 && zustand.matches(Regex("arbeitet|gleich|leerlauf|haengt"))
        val dreht = (zustand == "arbeitet" || zustand == "gleich") && design == "keks"
        val h = halb
        val m = groesse / 56f // Zeichen wachsen mit der Blase
        // RAND: Platz für den Schatten im Fenster, auch beim Wachsen mit der Stimme (1,3fach); die halbe Pille liegt am Rand an
        Box(Modifier.padding(start = if (h < 0) 0.dp else RAND.dp, end = if (h > 0) 0.dp else RAND.dp, top = RAND.dp, bottom = RAND.dp)) {
            // Nur der Körper wächst mit der Stimme, das Zeichen bleibt ruhig
            BlasenBild(
                design, farbe, dunkel(hell), zustand == "liest", groesse.dp, zacken = zacken, halb = h,
                // Der Keks dreht sich beim Arbeiten, seine Kante zeigt nur den Timer im Halt; der Kreis zeigt alles am Bogen
                // Glas: die Lichtpunkte der Kante wandern, der Countdown füllt sie, der Halt-Timer nimmt die Tönung zurück
                lauf = { if (zustand == "arbeitet" && (design == "kreis" || design == "glas")) lauf else null },
                fuell = { when (zustand) { "gleich" -> if (design != "keks") fuell else null; "halt" -> if (design == "glas") null else haltRest; else -> null } },
                rest = { if (zustand == "halt") haltRest else 1f }, milchig = milchig, weich = weich,
                licht = { neigung }, gedrueckt = { gedrueckt },
                // als Pille drehen die Zacken weiter; das Glas wächst nicht mit der Stimme, seine Unterlage könnte nicht mit
                drehung = { if (dreht) drehung else 0f }, skala = { if (design == "glas") 1f else wachsen },
            ) { tinte ->
                when {
                    tippt && finger < 0 -> Tippen(tinte, (24 * m).dp)
                    tippt -> Text("$finger", color = tinte, fontSize = (24 * m).sp, fontWeight = FontWeight.Bold)
                    zustand == "gleich" -> Text("$rest", color = tinte, fontSize = (24 * m).sp, fontWeight = FontWeight.Bold)
                    zustand == "frage" -> Text("?", color = tinte, fontSize = (26 * m).sp, fontWeight = FontWeight.Bold)
                    zustand == "haengt" -> Text("!", color = tinte, fontSize = (26 * m).sp, fontWeight = FontWeight.Bold)
                    zustand == "halt" -> Zeichen(tinte, abspielen = true, groesse = (20 * m).dp)
                    zustand == "liest" -> Auge(tinte, (22 * m).dp)
                    else -> Zeichen(tinte, abspielen = false, groesse = (20 * m).dp)
                }
            }
        }
    }

    /** Frage des Agenten als Sprechblase, Knöpfe wie in der Meldung von agent-adb ask. */
    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    @Composable
    private fun Frage() {
        val s = MaterialTheme.colorScheme
        fun antwort(a: String, z: String) {
            RandDienst.log("knopf frage $a text=${anweisung.isNotBlank()}")
            if (a != "pause" && anweisung.isNotBlank()) schreibe("anweisung", anweisung.trim()) // agent-adb ask gibt sie aus, auch beim Stoppen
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
                    Box(Modifier.size(40.dp).clip(MaterialShapes.Cookie9Sided.toShape()).background(Color(Aussehen.farbe(schema, "frage"))),
                        contentAlignment = Alignment.Center) { Text("?", color = tinte(Color(Aussehen.farbe(schema, "frage"))), fontSize = 20.sp, fontWeight = FontWeight.Bold) }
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
                val rand = PaddingValues(horizontal = 6.dp, vertical = 10.dp) // drei Knöpfe nebeneinander: „Agent stoppen“ in einer Zeile
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { antwort("stop", "aus") }, Modifier.weight(1f), contentPadding = rand,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = s.error)) { Text(stringResource(R.string.stop_agent), maxLines = 1) }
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
                    Box(Modifier.size(40.dp).clip(MaterialShapes.Cookie9Sided.toShape()).background(Color(Aussehen.farbe(schema, "halt"))),
                        contentAlignment = Alignment.Center) { Zeichen(tinte(Color(Aussehen.farbe(schema, "halt"))), abspielen = false) }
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
                // Erst wählen, dann ein Knopf, der die Nachricht mitnimmt: Stoppen braucht zwei Tipps, Fortsetzen einen
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    listOf(false to R.string.seg_resume, true to R.string.seg_stop).forEachIndexed { i, (stop, text) ->
                        SegmentedButton(stoppen == stop, { stoppen = stop }, SegmentedButtonDefaults.itemShape(i, 2)) { Text(stringResource(text), maxLines = 1) }
                    }
                }
                val text = anweisung.isNotBlank()
                Button(onClick = {
                    RandDienst.log("knopf halt ${if (stoppen) "stop" else "weiter"} text=$text")
                    if (stoppen) stop()
                    else {
                        if (text) schreibe("anweisung", anweisung.trim())
                        if (weiter()) anweisung = ""
                    }
                }, Modifier.fillMaxWidth(), colors = if (stoppen) ButtonDefaults.buttonColors(s.error, s.onError) else ButtonDefaults.buttonColors()) {
                    Text(stringResource(when {
                        stoppen && text -> R.string.send_stop
                        stoppen -> R.string.stop_agent
                        text -> R.string.send_resume
                        else -> R.string.resume_agent
                    }), maxLines = 1)
                }
            }
        }
    }

    companion object {
        private const val RAND = 20 // dp um die Blase im Fenster
        const val PAUSE_MAX = 10 * 60_000L // länger hält niemand an: dann stoppt der Agent, später neu starten
        private var aktiv: Blase? = null
        // Unschärfe-Unterlage fürs Glas: eine je Prozess, damit keine Blase eine fremde liegen lässt (ein Fleck blieb stehen)
        private var unterlage: Dialog? = null // für Antwort.java: Knöpfe der Meldung „Agent pausiert“
        @JvmStatic fun ausMeldung(antwort: String) = aktiv?.ausMeldung(antwort)
        @JvmStatic fun imHalt() = aktiv != null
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

    // Am Bildschirmrand nähme sich sonst die Zurück-Geste jedes waagerechte Ziehen (ACTION_CANCEL): die halbe Pille liegt
    // ganz in ihrer Zone und ließe sich nur senkrecht schieben, also nie wieder herausziehen
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (changed) systemGestureExclusionRects = listOf(Rect(0, 0, r - l, b - t))
    }
}
