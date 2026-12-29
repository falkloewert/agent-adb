package io.github.falkloewert.agentadb

import android.content.SharedPreferences
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.offset
import androidx.core.graphics.ColorUtils
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin

/** Aussehen der Blase, Einstellungen in „einstellungen“: blase_design keks|kreis|glas, schema_<design> (eins der drei
 *  Schemas des Designs, jedes Design merkt sich seins), blase_hell system|hell|dunkel, blase_groesse s|m|l, zacken_keks, glas_modus milchig|klar.
 *  schema_rand blase|klassisch|pastell|kraeftig färbt den Rand, „blase“ (Standard) übernimmt das Schema der Blase.
 *  farbe() ist die eine Quelle für Rand, Blase und App. Der Ton ändert sich je Schema,
 *  die Bedeutung nie (blau arbeitet, orange Frage, violett Halt, rot nicht abgemeldet (Verlauf), grün fertig, „liest“ immer grau). */
object Aussehen {
    const val GRAU = 0xFF9E9E9E.toInt()
    const val ZACKEN = 9
    const val HALB = 0.5f // am Rand genau die halbe Blase, ihre Mitte liegt auf der Bildschirmkante
    private val ZUSTAENDE = listOf("arbeitet", "frage", "halt", "fertig", "leerlauf")
    private fun farben(vararg f: Long) = f.map { it.toInt() }
    /** Je Schema die Farben in der Reihenfolge von ZUSTAENDE (Werte aus dem Mock-up v2). */
    val SCHEMEN = mapOf(
        "klassisch" to farben(0xFF4C8DFF, 0xFFFF9800, 0xFFB388FF, 0xFF3DDC84, 0xFFFFFFFF),
        "pastell" to farben(0xFF8AB4F8, 0xFFFDD663, 0xFFC58AF9, 0xFF81C995, 0xFFE8EAED),
        "kraeftig" to farben(0xFF2962FF, 0xFFFF6D00, 0xFFAA00FF, 0xFF00C853, 0xFFECEFF1),
    )
    val DESIGNS = mapOf(
        "keks" to listOf("klassisch", "pastell", "kraeftig"), "kreis" to listOf("klassisch", "pastell", "kraeftig"),
        "glas" to listOf("klassisch", "pastell", "kraeftig"),
    )

    val GROESSEN = mapOf("s" to 46, "m" to 56, "l" to 68)

    fun design(e: SharedPreferences) = e.getString("blase_design", null)?.takeIf { it in DESIGNS } ?: "keks"
    fun schema(e: SharedPreferences, d: String = design(e)) =
        e.getString("schema_$d", null)?.takeIf { it in DESIGNS.getValue(d) } ?: DESIGNS.getValue(d)[0]
    /** Schema des Rands, ohne eigene Wahl das der Blase. */
    fun randSchema(e: SharedPreferences) = e.getString("schema_rand", null)?.takeIf { it in SCHEMEN } ?: schema(e)
    fun hell(e: SharedPreferences) = e.getString("blase_hell", null) ?: "system"
    fun groesse(e: SharedPreferences) = GROESSEN[e.getString("blase_groesse", null)] ?: 56
    fun zacken(e: SharedPreferences) = e.getInt("zacken_keks", ZACKEN)
    /** Glas wie Apples Varianten: milchig (Regular, Standard) oder klar (Clear). */
    fun milchig(e: SharedPreferences) = e.getString("glas_modus", null) != "klar"
    /** Unschärfe hinter dem Glas in dp. */
    fun unschaerfe(milchig: Boolean) = if (milchig) 16f else 6f

    @JvmStatic fun farbe(e: SharedPreferences, z: String?) = farbe(schema(e), z)
    @JvmStatic fun randFarbe(e: SharedPreferences, z: String?) = farbe(randSchema(e), z)
    fun farbe(schema: String, z: String?): Int {
        if (z == "liest") return GRAU
        val i = ZUSTAENDE.indexOf(if (z == "gleich") "arbeitet" else z)
        return SCHEMEN.getValue(schema)[if (i < 0) 0 else i]
    }
}

/** Erscheinungsbild aufgelöst: System folgt dem Dunkelmodus des Geräts. */
@Composable
internal fun dunkel(hell: String) = when (hell) { "dunkel" -> true; "hell" -> false; else -> isSystemInDarkTheme() }

private val DUNKEL = Color(0xFF1E1F25)

/** Ein Umlauf des Bogens beim Arbeiten (Kreis), ruhig statt hektisch. */
internal const val LAUF_MS = 3_200

/** Zeichen auf farbigem Körper: dunkler Ton derselben Farbe, auf dunklen Farben weiß (was mehr Kontrast hat). */
internal fun tinte(c: Color): Color {
    if (c.luminance() < 0.2f) return Color.White
    val hsl = FloatArray(3).also { ColorUtils.colorToHSL(c.toArgb(), it) }
    hsl[1] = hsl[1].coerceAtMost(0.9f); hsl[2] = 0.13f
    return Color(ColorUtils.HSLToColor(hsl))
}

private fun heller(c: Color, d: Float): Color {
    val hsl = FloatArray(3).also { ColorUtils.colorToHSL(c.toArgb(), it) }
    hsl[2] = (hsl[2] + d).coerceIn(0f, 1f)
    return Color(ColorUtils.HSLToColor(hsl))
}

/** Umriss in s, beginnt oben und läuft im Uhrzeigersinn: Keks (Zacken als Kosinus über den Umfang, der Leuchtabschnitt liegt
 *  genau auf der Kante) oder Kreis (Keks ohne Zacken). Als halbe Pille (halb -1: am linken Rand, 1: rechts) ist s schmaler als
 *  hoch: dieselbe ganze Form, die der Bildschirmrand abschneidet. nurSichtbar: nur das Stück im Bild, offen (für Timer und Bogen). */
private fun umriss(design: String, zacken: Int, halb: Int, s: Size, versatz: Float = 0f, phase: Float = 0f, ziel: Path = Path(), nurSichtbar: Boolean = false) = ziel.apply {
    reset()
    val tiefe = if (design == "keks") 0.08f else 0f
    val r = if (halb == 0) s.width / 2 else s.height / 2
    val mx = versatz + when { halb > 0 -> r; halb < 0 -> s.width - r; else -> s.width / 2 }
    val my = versatz + s.height / 2
    // t: 0 oben, π/2 rechts, π unten. Am Rand endet das sichtbare Stück dort, wo die Form aus dem Bild läuft
    val offen = nurSichtbar && halb != 0
    val grenze = if (offen) asin(((s.width - r) / r).coerceIn(-1f, 1f)) else 0f
    val von = when { !offen -> 0f; halb > 0 -> PI.toFloat() - grenze; else -> -grenze }
    val bis = if (offen) von + PI.toFloat() + 2 * grenze else 2 * PI.toFloat()
    val n = 180
    for (i in 0..n) {
        if (!offen && i == n) break
        val t = von + (bis - von) * i / n
        val rt = r * (1 + tiefe * cos(zacken * (t - phase))) / (1 + tiefe) // phase: um phase gedrehter Keks
        val x = mx + rt * cos(t - PI.toFloat() / 2)
        val y = my + rt * sin(t - PI.toFloat() / 2) * if (halb == 0) s.height / s.width else 1f
        if (i == 0) moveTo(x, y) else lineTo(x, y)
    }
    if (!offen) close()
}

/** Körper, Kante und Zeichen der Blase in einem Design. Hell: farbiger Körper, dunkles Zeichen; dunkel: dunkler Körper,
 *  Zeichen und Kante in der Zustandsfarbe. Auf der Kante leuchtet: lauf (Position eines umlaufenden Abschnitts 0…1, beim
 *  Arbeiten) und fuell (Anteil der Kante von oben im Uhrzeigersinn, Countdown füllt, Timer im Halt leert), null = nichts.
 *  Die Lambdas liest erst das Zeichnen: Animation zeichnet neu, ohne neu zu komponieren. halb: -1/1 halbe Pille links/rechts.
 *  lage verschiebt, vergrößert und dreht das Zeichen als Ganzes (halbe Pille, samt Schatten beim Glas). */
@Composable
internal fun BlasenBild(
    design: String, farbe: Color, dunkel: Boolean, liest: Boolean, groesse: Dp, modifier: Modifier = Modifier,
    zacken: Int = Aussehen.ZACKEN, halb: Int = 0, lauf: () -> Float? = { null }, fuell: () -> Float? = { null },
    drehung: () -> Float = { 0f }, skala: () -> Float = { 1f }, milchig: Boolean = true, weich: Boolean = false,
    rest: () -> Float = { 1f }, licht: () -> Float = { 0f }, gedrueckt: () -> Boolean = { false }, lage: Modifier = Modifier,
    zeichen: @Composable (Color) -> Unit,
) {
    if (design == "glas") return GlasBild(farbe, liest, groesse, modifier, halb, milchig, weich, lauf, fuell, rest, licht, gedrueckt, lage, zeichen)
    val grund = if (liest) Color(Aussehen.GRAU) else farbe
    val koerper = if (dunkel) DUNKEL else grund
    val tinte = if (dunkel) grund else tinte(grund)
    val kante = when {
        dunkel -> grund.copy(alpha = 0.45f)
        else -> heller(grund, 0.16f) // hell: eine Stufe heller, bei jedem Design und auch als halbe Pille
    }
    val licht = if (dunkel) heller(grund, 0.1f) else if (grund.luminance() > 0.5f) tinte else Color.White
    val form = remember(design, zacken, halb) { GenericShape { s, _ -> addPath(umriss(design, zacken, halb, s)) } }
    Box(modifier.size(if (halb != 0) groesse * Aussehen.HALB else groesse, groesse), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxSize()
            .graphicsLayer { scaleX = skala(); scaleY = skala() }
            // Schatten außerhalb der drehenden, durchsichtigen Ebene: die schneidet sonst ab, was über ihren Rand ragt, und
            // der Versatz nach unten liefe mit dem Keks im Kreis
            .dropShadow(form, Shadow(7.dp, Color.Black, offset = DpOffset(0.dp, 4.dp), alpha = if (liest) 0.33f else 0.55f))
            .dropShadow(form, Shadow(7.dp, Color.Black, alpha = if (liest) 0.2f else 0.35f))
            // Die halbe Pille dreht nicht als Ganzes (ihre Mitte ist nicht die des Keks), dort wandern die Zacken entlang der Kante
            .graphicsLayer { rotationZ = if (halb == 0) drehung() else 0f; alpha = if (liest) 0.75f else 1f }
            .then(if (halb == 0) Modifier.background(koerper, form) else Modifier)
            .drawWithCache {
                val k = 3.dp.toPx()
                val innen = Size(size.width - k, size.height - k)
                val pfad = umriss(design, zacken, halb, innen, k / 2)
                val koerperPfad = umriss(design, zacken, halb, size)
                // Timer und Bogen laufen als halbe Pille nur über das sichtbare Stück
                val messer = PathMeasure().apply { setPath(umriss(design, zacken, halb, innen, k / 2, nurSichtbar = true), halb == 0) }
                val l = messer.length
                val stueck = Path()
                val koerperTemp = Path()
                val randTemp = Path()
                val schein = Stroke(k * 2.6f, cap = StrokeCap.Round)
                val strich = Stroke(k, cap = StrokeCap.Round)
                onDrawBehind {
                    val phase = if (halb != 0 && design == "keks") drehung() * PI.toFloat() / 180 else 0f
                    if (halb != 0) drawPath(if (phase == 0f) koerperPfad else umriss(design, zacken, halb, size, 0f, phase, koerperTemp), koerper)
                    val rand = if (phase == 0f) pfad else umriss(design, zacken, halb, innen, k / 2, phase, randTemp)
                    if (kante.alpha > 0f) drawPath(rand, kante, style = Stroke(k))
                    stueck.reset()
                    fuell()?.let { if (it > 0f) messer.getSegment(0f, it.coerceAtMost(1f) * l, stueck, true) }
                    lauf()?.let {
                        val von = it * l
                        val bis = von + 0.22f * l
                        messer.getSegment(von, minOf(bis, l), stueck, true)
                        if (bis > l) messer.getSegment(0f, bis - l, stueck, true)
                    }
                    if (!stueck.isEmpty) {
                        drawPath(stueck, licht.copy(alpha = 0.3f), style = schein)
                        drawPath(stueck, licht, style = strich)
                    }
                }
            })
        Box(lage) { zeichen(tinte) }
    }
}

/** Strichbreite in px, wenn Zeichen nur als Umriss erscheinen (klares Glas), 0 = gefüllt. */
internal val LocalUmriss = compositionLocalOf { 0f }

/** Lese-Zeichen: Auge, der Agent schaut nur zu. */
@Composable
internal fun Auge(farbe: Color, groesse: Dp = 22.dp) {
    val umriss = LocalUmriss.current
    Canvas(Modifier.size(groesse)) {
        val w = size.width / 11
        // als Umriss: zwei Linien um den Strich des Ovals, damit er wie eine hohle Glasröhre aussieht
        if (umriss > 0) for (d in listOf(-w / 2, w / 2))
            drawOval(farbe, Offset(-d, size.height * 0.22f - d), Size(size.width + 2 * d, size.height * 0.56f + 2 * d), style = Stroke(umriss))
        else drawOval(farbe, Offset(0f, size.height * 0.22f), Size(size.width, size.height * 0.56f), style = Stroke(w))
        drawCircle(farbe, size.minDimension * 0.17f, style = if (umriss > 0) Stroke(umriss) else Fill)
    }
}

/** Tipp-Zeichen: Punkt mit Ring, wie ein Finger auf dem Glas. */
@Composable
internal fun Tippen(farbe: Color, groesse: Dp = 24.dp) {
    val umriss = LocalUmriss.current
    Canvas(Modifier.size(groesse)) {
        drawCircle(farbe, size.minDimension * 0.2f, style = if (umriss > 0) Stroke(umriss) else Fill)
        drawCircle(farbe.copy(alpha = 0.6f), size.minDimension * 0.42f, style = Stroke(size.width / 12))
    }
}

/** Pause (zwei Balken) oder Weiter (Dreieck), gezeichnet wie die Symbole in Start.kt. */
@Composable
internal fun Zeichen(farbe: Color, abspielen: Boolean, groesse: Dp = 20.dp) {
    val umriss = LocalUmriss.current
    Canvas(Modifier.size(groesse)) {
        val stil = if (umriss > 0) Stroke(umriss, join = StrokeJoin.Round) else Fill
        if (abspielen) {
            val pfad = Path().apply {
                moveTo(size.width * 0.22f, size.height * 0.1f)
                lineTo(size.width * 0.9f, size.height * 0.5f)
                lineTo(size.width * 0.22f, size.height * 0.9f)
                close()
            }
            drawPath(pfad, farbe, style = stil)
        } else {
            val b = size.width * 0.28f
            for (links in listOf(size.width * 0.14f, size.width * 0.58f))
                drawRoundRect(farbe, Offset(links, size.height * 0.08f), Size(b, size.height * 0.84f), CornerRadius(b / 2), style = stil)
        }
    }
}

private val WEISS = Color.White

/** Lichtkeulen der Kante: Stärke wie |cos| des Winkels zur Lichtquelle (Rim light wie bei Kyant0/AndroidLiquidGlass), oben
 *  links hell, unten rechts schwächer, dazwischen fast nichts. Als Farbverlauf rundherum, Start bei 0° (rechts). */
private val KEULEN = (0..36).map { k ->
    val c = cos(k * 10f * PI.toFloat() / 180)
    k / 36f to WEISS.copy(alpha = if (c > 0) c else -c * 0.55f)
}.toTypedArray()

/** Glas im Stil von Apples Liquid Glass (WWDC25 „Meet Liquid Glass“, HIG Materials). Den Bildschirm dahinter darf ein Overlay
 *  nicht lesen, also keine echte Lichtbrechung: weich zeichnet das System ihn hinter einem eigenen Fenster (Blase.kt,
 *  Unterlage), hier kommt darüber, was das Material ausmacht: dünne Füllung (milchig mehr Weiß, klar fast nichts und dafür
 *  leicht abgedunkelt, damit das Zeichen lesbar bleibt), sparsame Tönung in der Zustandsfarbe, Licht als zwei Keulen auf der
 *  Kante (licht: Winkel der Lichtquelle in Grad, folgt der Neigung des Geräts; beim Arbeiten laufen sie um), dünne helle
 *  Innenkante oben, schwache unten, weicher Schatten nur außen. Gedrückt leuchtet es auf. Ohne Unschärfe (weich = false: vor
 *  Android 12, Akkusparmodus, App-Vorschau) mehr Weiß als Ersatz. Countdown füllt die Kante (fuell), der Halt-Timer nimmt die
 *  Tönung zurück (rest). Zeichen weiß, klar leicht durchsichtig, milchig voll mit mehr Schatten.
 *  Halbe Pille: der Teil des Kreises, der im Bild liegt (passt so zur Unterlage, die zur Hälfte über den Rand ragt). */
@Composable
private fun GlasBild(
    farbe: Color, liest: Boolean, groesse: Dp, modifier: Modifier, halb: Int, milchig: Boolean, weich: Boolean,
    lauf: () -> Float?, fuell: () -> Float?, rest: () -> Float, licht: () -> Float, gedrueckt: () -> Boolean,
    lage: Modifier, zeichen: @Composable (Color) -> Unit,
) {
    val grund = if (liest) Color(Aussehen.GRAU) else farbe
    Box(modifier.size(if (halb != 0) groesse * Aussehen.HALB else groesse, groesse).alpha(if (liest) 0.85f else 1f), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxSize().drawWithCache {
            val r = size.height / 2
            val m = Offset(when { halb > 0 -> r; halb < 0 -> size.width - r; else -> size.width / 2 }, r)
            val kreis = Path().apply { addOval(Rect(m, r)) }
            val k = 1.dp.toPx()
            val schatten = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.argb(if (liest) 30 else 45, 0, 0, 0)
                maskFilter = android.graphics.BlurMaskFilter(8 * k, android.graphics.BlurMaskFilter.Blur.NORMAL)
            }
            val innenKante = Brush.verticalGradient(
                0f to WEISS.copy(alpha = 0.45f), 0.16f to Color.Transparent,
                0.86f to Color.Transparent, 1f to WEISS.copy(alpha = 0.1f), startY = m.y - r, endY = m.y + r,
            )
            val keulenPinsel = Brush.sweepGradient(*KEULEN, center = m)
            val randFarbeBasis = Brush.radialGradient(0.55f to Color.Transparent, 1f to grund, center = m, radius = r)
            val innenStrich = Stroke(2 * k)
            val grundStrich = Stroke(1.2f * k)
            val keulenStrich = Stroke(1.4f * k)
            val fuellStrich = Stroke(3 * k, cap = StrokeCap.Round)
            // Füllbogen: ganz ab oben rundherum, als halbe Pille nur über den Teil im Bild
            val halbWeite = if (halb == 0) 180f else 180f - Math.toDegrees(acos(((size.width - r) / r).coerceIn(-1f, 1f).toDouble())).toFloat()
            val bogenAb = when { halb > 0 -> 180f - halbWeite; halb < 0 -> -halbWeite; else -> -90f }
            val bogen = 2 * halbWeite
            val fuellOffset = Offset(m.x - r + 1.5f * k, m.y - r + 1.5f * k)
            val fuellSize = Size(2 * r - 3 * k, 2 * r - 3 * k)
            onDrawBehind {
                val druck = if (gedrueckt()) 1f else 0f
                // Weicher Schatten nur außen: unter dem Glas sähe man ihn durch
                clipPath(kreis, ClipOp.Difference) {
                    drawIntoCanvas { it.nativeCanvas.drawCircle(m.x, m.y + 3 * k, r, schatten) }
                }
                val toenung = (if (milchig) 0.2f else 0.14f) * rest().coerceIn(0f, 1f)
                clipPath(kreis) {
                    if (!milchig) drawCircle(Color.Black.copy(alpha = 0.14f), r, m) // klar: leicht abgedunkelt wie Apples Clear
                    drawCircle(WEISS.copy(alpha = (if (milchig) 0.14f else 0.04f) + (if (weich) 0f else 0.16f) + 0.08f * druck), r, m)
                    drawCircle(grund.copy(alpha = toenung), r, m)
                    // Farbe sammelt sich zum Rand hin, die Mitte bleibt klarer
                    drawCircle(randFarbeBasis, r, m, alpha = (toenung * 1.6f).coerceIn(0f, 1f))
                    // Innenkante: oben hell, unten schwach (Licht von oben fällt durch das Glas)
                    drawCircle(innenKante, r - 1.6f * k, m, style = innenStrich)
                }
                // Kante: dünne Grundlinie, darauf die Lichtkeulen
                drawCircle(WEISS.copy(alpha = 0.16f), r - 0.6f * k, m, style = grundStrich)
                rotate(225f + (lauf()?.let { it * 360f } ?: licht()), m) {
                    drawCircle(keulenPinsel, r - 0.6f * k, m, alpha = 0.75f + 0.25f * druck,
                        style = keulenStrich, blendMode = BlendMode.Plus)
                }
                fuell()?.let {
                    drawArc(WEISS.copy(alpha = 0.9f), bogenAb, bogen * it.coerceIn(0f, 1f), false, fuellOffset, fuellSize, style = fuellStrich)
                }
            }
        })
        // Milchig: weißes Zeichen mit weichem Schatten. Klar: das Zeichen ist selbst aus Glas, fast durchsichtig mit hellem Umriss
        Box(lage, contentAlignment = Alignment.Center) {
            if (milchig) {
                Box(Modifier.offset(0.dp, 1.dp).alpha(0.45f)) { zeichen(Color.Black) }
                zeichen(WEISS)
            } else {
                zeichen(WEISS.copy(alpha = 0.25f))
                val strich = with(LocalDensity.current) { 1.2.dp.toPx() }
                CompositionLocalProvider(LocalUmriss provides strich) {
                    ProvideTextStyle(LocalTextStyle.current.copy(drawStyle = Stroke(strich))) { zeichen(WEISS.copy(alpha = 0.92f)) }
                }
            }
        }
    }
}
