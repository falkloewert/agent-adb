package io.github.falkloewert.agentadb

import android.content.SharedPreferences
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Aussehen der Blase, Einstellungen in „einstellungen“: blase_design keks|kreis, schema_<design> (eins der drei
 *  Schemas des Designs, jedes Design merkt sich seins), blase_hell system|hell|dunkel, blase_groesse s|m|l, zacken_keks.
 *  Das Schema färbt auch den Rand: farbe() ist die eine Quelle für Rand, Blase und App. Der Ton ändert sich je Schema,
 *  die Bedeutung nie (blau arbeitet, orange Frage, violett Halt, rot hängt, grün fertig, „liest“ immer grau). */
object Aussehen {
    const val GRAU = 0xFF9E9E9E.toInt()
    const val ZACKEN = 9
    private val ZUSTAENDE = listOf("arbeitet", "frage", "halt", "haengt", "fertig", "leerlauf")
    private fun farben(vararg f: Long) = f.map { it.toInt() }
    /** Je Schema die Farben in der Reihenfolge von ZUSTAENDE (Werte aus dem Mock-up v2). */
    val SCHEMEN = mapOf(
        "klassisch" to farben(0xFF4C8DFF, 0xFFFF9800, 0xFFB388FF, 0xFFFF3B30, 0xFF3DDC84, 0xFFFFFFFF),
        "pastell" to farben(0xFF8AB4F8, 0xFFFDD663, 0xFFC58AF9, 0xFFF28B82, 0xFF81C995, 0xFFE8EAED),
        "kraeftig" to farben(0xFF2962FF, 0xFFFF6D00, 0xFFAA00FF, 0xFFD50000, 0xFF00C853, 0xFFECEFF1),
    )
    val DESIGNS = mapOf("keks" to listOf("klassisch", "pastell", "kraeftig"), "kreis" to listOf("klassisch", "pastell", "kraeftig"))
    val GROESSEN = mapOf("s" to 46, "m" to 56, "l" to 68)

    fun design(e: SharedPreferences) = e.getString("blase_design", null)?.takeIf { it in DESIGNS } ?: "keks"
    fun schema(e: SharedPreferences, d: String = design(e)) =
        e.getString("schema_$d", null)?.takeIf { it in DESIGNS.getValue(d) } ?: DESIGNS.getValue(d)[0]
    fun hell(e: SharedPreferences) = e.getString("blase_hell", null) ?: "system"
    fun groesse(e: SharedPreferences) = GROESSEN[e.getString("blase_groesse", null)] ?: 56
    fun zacken(e: SharedPreferences) = e.getInt("zacken_keks", ZACKEN)

    @JvmStatic fun farbe(e: SharedPreferences, z: String?) = farbe(schema(e), z)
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
 *  genau auf der Kante), Kreis (Keks ohne Zacken), oder halbe Pille (halb -1: am linken Rand, gerade Seite links; 1: rechts),
 *  deren runde Seite eine Hälfte davon ist, beim Keks also mit Zacken. */
private fun umriss(design: String, zacken: Int, halb: Int, s: Size, versatz: Float = 0f, phase: Float = 0f) = Path().apply {
    val tiefe = if (design == "keks") 0.08f else 0f
    val n = 180
    val oben = versatz
    val unten = versatz + s.height
    // Mitte und Halbmesser des runden Teils; die Pille ist breiter als ihr Halbkreis, der Rest ist gerade
    val r = if (halb == 0) s.width / 2 else minOf(s.width, s.height / 2)
    val mx = when { halb > 0 -> versatz + r; halb < 0 -> versatz + s.width - r; else -> versatz + s.width / 2 }
    val my = versatz + s.height / 2
    // t wie beim ganzen Keks: 0 oben, π/2 rechts, π unten; die Pille zeigt die Hälfte zur Bildschirmmitte
    val von = if (halb > 0) PI.toFloat() else 0f
    val bis = if (halb == 0) 2 * PI.toFloat() else von + PI.toFloat()
    val schritte = if (halb == 0) n else n / 2
    if (halb > 0) { moveTo(mx, oben); lineTo(versatz + s.width, oben); lineTo(versatz + s.width, unten); lineTo(mx, unten) }
    if (halb < 0) moveTo(versatz, oben)
    for (i in 0..schritte) {
        if (halb == 0 && i == schritte) break
        val t = von + (bis - von) * i / schritte
        // Pille: Zacken laufen zu den Ecken hin aus, sonst entsteht am Übergang zur Geraden eine Stufe
        val d = if (halb == 0) tiefe else tiefe * sin(t - von)
        val rt = r * (1 + d * cos(zacken * (t - phase))) / (1 + d) // phase: um phase gedrehter Keks
        val x = mx + rt * cos(t - PI.toFloat() / 2)
        val y = my + rt * sin(t - PI.toFloat() / 2) * if (halb == 0) s.height / s.width else 1f
        if (halb == 0 && i == 0) moveTo(x, y) else lineTo(x, y)
    }
    if (halb < 0) lineTo(versatz, unten)
    close()
}

/** Körper, Kante und Zeichen der Blase in einem Design. Hell: farbiger Körper, dunkles Zeichen; dunkel: dunkler Körper,
 *  Zeichen und Kante in der Zustandsfarbe. Auf der Kante leuchtet: lauf (Position eines umlaufenden Abschnitts 0…1, beim
 *  Arbeiten) und fuell (Anteil der Kante von oben im Uhrzeigersinn, Countdown füllt, Timer im Halt leert), null = nichts.
 *  Die Lambdas liest erst das Zeichnen: Animation zeichnet neu, ohne neu zu komponieren. halb: -1/1 halbe Pille links/rechts. */
@Composable
internal fun BlasenBild(
    design: String, farbe: Color, dunkel: Boolean, liest: Boolean, groesse: Dp, modifier: Modifier = Modifier,
    zacken: Int = Aussehen.ZACKEN, halb: Int = 0, lauf: () -> Float? = { null }, fuell: () -> Float? = { null },
    drehung: () -> Float = { 0f }, skala: () -> Float = { 1f }, zeichen: @Composable (Color) -> Unit,
) {
    val grund = if (liest) Color(Aussehen.GRAU) else farbe
    val koerper = if (dunkel) DUNKEL else grund
    val tinte = if (dunkel) grund else tinte(grund)
    val kante = when {
        dunkel -> grund.copy(alpha = 0.45f)
        else -> heller(grund, 0.16f) // hell: eine Stufe heller, bei jedem Design und auch als halbe Pille
    }
    val licht = if (dunkel) heller(grund, 0.1f) else if (grund.luminance() > 0.5f) tinte else Color.White
    val form = remember(design, zacken, halb) { GenericShape { s, _ -> addPath(umriss(design, zacken, halb, s)) } }
    Box(modifier.size(if (halb != 0) groesse * 0.6f else groesse, groesse), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxSize()
            .graphicsLayer { scaleX = skala(); scaleY = skala() }
            // Schatten außerhalb der drehenden, durchsichtigen Ebene: die schneidet sonst ab, was über ihren Rand ragt, und
            // der Versatz nach unten liefe mit dem Keks im Kreis
            .dropShadow(form, Shadow(7.dp, Color.Black, offset = DpOffset(0.dp, 4.dp), alpha = if (liest) 0.33f else 0.55f))
            .dropShadow(form, Shadow(7.dp, Color.Black, alpha = if (liest) 0.2f else 0.35f))
            // Die halbe Pille dreht nicht als Ganzes (die gerade Seite bleibt am Rand), dort wandern die Zacken entlang der Kante
            .graphicsLayer { rotationZ = if (halb == 0) drehung() else 0f; alpha = if (liest) 0.75f else 1f }
            .then(if (halb == 0) Modifier.background(koerper, form) else Modifier)
            .drawWithCache {
                val k = 3.dp.toPx()
                val innen = Size(size.width - k, size.height - k)
                val pfad = umriss(design, zacken, halb, innen, k / 2)
                val koerperPfad = umriss(design, zacken, halb, size)
                val messer = PathMeasure().apply { setPath(pfad, true) }
                val l = messer.length
                val stueck = Path()
                val schein = Stroke(k * 2.6f, cap = StrokeCap.Round)
                val strich = Stroke(k, cap = StrokeCap.Round)
                onDrawBehind {
                    val phase = if (halb != 0 && design == "keks") drehung() * PI.toFloat() / 180 else 0f
                    if (halb != 0) drawPath(if (phase == 0f) koerperPfad else umriss(design, zacken, halb, size, 0f, phase), koerper)
                    val rand = if (phase == 0f) pfad else umriss(design, zacken, halb, innen, k / 2, phase)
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
        zeichen(tinte)
    }
}

/** Lese-Zeichen: Auge, der Agent schaut nur zu. */
@Composable
internal fun Auge(farbe: Color, groesse: Dp = 22.dp) {
    Canvas(Modifier.size(groesse)) {
        drawOval(farbe, Offset(0f, size.height * 0.22f), Size(size.width, size.height * 0.56f), style = Stroke(size.width / 11))
        drawCircle(farbe, size.minDimension * 0.17f)
    }
}

/** Tipp-Zeichen: Punkt mit Ring, wie ein Finger auf dem Glas. */
@Composable
internal fun Tippen(farbe: Color, groesse: Dp = 24.dp) {
    Canvas(Modifier.size(groesse)) {
        drawCircle(farbe, size.minDimension * 0.2f)
        drawCircle(farbe.copy(alpha = 0.6f), size.minDimension * 0.42f, style = Stroke(size.width / 12))
    }
}

/** Pause (zwei Balken) oder Weiter (Dreieck), gezeichnet wie die Symbole in Start.kt. */
@Composable
internal fun Zeichen(farbe: Color, abspielen: Boolean, groesse: Dp = 20.dp) {
    Canvas(Modifier.size(groesse)) {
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
