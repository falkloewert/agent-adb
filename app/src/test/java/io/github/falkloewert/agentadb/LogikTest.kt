package io.github.falkloewert.agentadb

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class LogikTest {

    private fun baueWav(rate: Int, kanaele: Int, samples: ShortArray): ByteArray {
        val datenBytes = samples.size * 2
        val buf = ByteBuffer.allocate(44 + datenBytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray())
        buf.putInt(36 + datenBytes)
        buf.put("WAVE".toByteArray())
        buf.put("fmt ".toByteArray())
        buf.putInt(16)
        buf.putShort(1) // PCM
        buf.putShort(kanaele.toShort())
        buf.putInt(rate)
        buf.putInt(rate * kanaele * 2)
        buf.putShort((kanaele * 2).toShort())
        buf.putShort(16)
        buf.put("data".toByteArray())
        buf.putInt(datenBytes)
        for (s in samples) buf.putShort(s)
        return buf.array()
    }

    @Test
    fun wavPegelNormalisiertZweiFenster() {
        // 1000 Hz, mono -> 40 Samples je 40-ms-Fenster: erst leise (5000), dann laut (20000)
        val samples = ShortArray(80) { if (it < 40) 5000 else 20000 }
        val p = RandDienst.pegel(baueWav(1000, 1, samples))
        assertNotNull(p)
        assertEquals(2, p!!.size)
        assertEquals(0.25f, p[0], 0.01f)
        assertEquals(1.0f, p[1], 0.01f)
    }

    @Test
    fun wavPegelKurzesAudioKeinAbsturz() {
        // Kürzer als 40 ms (nur 5 Samples bei 1000 Hz)
        val p = RandDienst.pegel(baueWav(1000, 1, ShortArray(5) { 10000 }))
        assertNotNull(p)
        assertEquals(1, p!!.size)
        assertEquals(1.0f, p[0], 0.01f)
    }

    @Test
    fun wavPegelNegativerChunkKeineEndlosschleife() {
        val kaputt = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(56)
            put("WAVE".toByteArray())
            put("JUNK".toByteArray())
            putInt(-8) // hätte früher i += 8 + (-8) == i (Endlosschleife) ausgelöst
        }.array()
        assertNull(RandDienst.pegel(kaputt))
    }

    @Test
    fun wavPegelNullRateUndFremdformat() {
        assertNull(RandDienst.pegel(baueWav(0, 1, ShortArray(10) { 100 })))
        assertNull(RandDienst.pegel("kein wav".toByteArray()))
        assertNull(RandDienst.pegel(null as ByteArray?))
    }

    @Test
    fun xmlAttrEscapedUndFiltertUngueltigeZeichen() {
        val sb = StringBuilder()
        val emoji = "\uD83D\uDE00" // gültiges Surrogatpaar
        val text = "a&b<c>\"d\"\n\r\t\u0007\uFFFE\uFFFF\uD83D${emoji}\uDE00"
        Bedienhilfe.attr(sb, "text", text)
        assertEquals(" text=\"a&amp;b&lt;c&gt;&quot;d&quot;&#10;&#13;\t\uFFFD\uFFFD\uFFFD$emoji\uFFFD\"", sb.toString())
    }

    @Test
    fun gestePunktePrueftGrenzenUndNaN() {
        val ok = Bedienhilfe.parsePunkte("100,200,60;300,400,400")
        assertEquals(2, ok.size)
        assertEquals(100f, ok[0][0], 0.01f)
        assertEquals(400f, ok[1][2], 0.01f)

        val ungueltig = listOf(
            "",
            ";;;",
            "NaN,10,50",
            "10,Infinity,50",
            "-1,10,50",
            "10,20",
            "10,20,9500", // über 9-s-Broadcast-ANR-Grenze
            "10,20,100;10,20,${Long.MAX_VALUE}", // Long-Überlauf verhindern
        )
        for (fall in ungueltig) {
            var geworfen = false
            try {
                Bedienhilfe.parsePunkte(fall)
            } catch (_: IllegalArgumentException) {
                geworfen = true
            }
            assertTrue("Hätte fehlschlagen müssen: $fall", geworfen)
        }
    }

    @Test
    fun fingerBeendetCountdownNurBeiUeberlappungDanach() {
        // Nutzer tippte im Leerlauf (t=0), 4,5 s später startet neuer 5er-Countdown -> darf NICHT nach 0,5 s abbrechen
        assertFalse(Blase.fingerBeendetCountdown("gleich", fingerSeit = 0L, gleichSeit = 4500L))
        // Nutzer tippt während des 5er-Countdowns -> Tipp-Countdown überdauert ihn und gewinnt
        assertTrue(Blase.fingerBeendetCountdown("gleich", fingerSeit = 5000L, gleichSeit = 4500L))
        assertTrue(Blase.fingerBeendetCountdown("gleich", fingerSeit = 4500L, gleichSeit = 4500L))
        // Außerhalb von gleich nie
        assertFalse(Blase.fingerBeendetCountdown("arbeitet", fingerSeit = 5000L, gleichSeit = 4500L))
    }

    @Test
    fun aussehenFarbenUndFallbacks() {
        assertEquals(Aussehen.GRAU, Aussehen.farbe("klassisch", "liest"))
        assertEquals(Aussehen.GRAU, Aussehen.farbe("kraeftig", "liest"))
        assertEquals(Aussehen.farbe("klassisch", "arbeitet"), Aussehen.farbe("klassisch", "gleich"))
        assertEquals(Aussehen.farbe("pastell", "arbeitet"), Aussehen.farbe("pastell", "unbekannt"))
        for (schema in listOf("klassisch", "pastell", "kraeftig")) {
            val zustaende = listOf("arbeitet", "frage", "halt", "fertig", "leerlauf")
            assertEquals(zustaende.size, zustaende.map { Aussehen.farbe(schema, it) }.toSet().size)
        }
    }

    @Test
    fun verlaufLiestJsonVollstaendig() {
        val j = JSONObject(
            """
            {
              "stand": 1700000100,
              "wartend": [{"titel": "Thread B", "zweck": "Kurz pruefen", "seit": 1700000050, "link": "https://example.org/t/2"}],
              "laeufe": [{
                "titel": "Thread A", "zweck": "WLAN testen", "link": null,
                "von": 1700000000, "bis": 1700000090, "zustand": "beendet",
                "ergebnis": "fertig", "satz": "Erledigt.", "wartete": 12,
                "halts": 1, "haltzeit": 30, "fragen": 2, "lesen": 4,
                "befehle": [["input tap", 3], ["?", 1]]
              }]
            }
            """.trimIndent()
        )
        val v = Verlauf.lesen(j, 123L to 456L)
        assertEquals(1700000100L, v.stand)
        assertEquals(1, v.wartend.size)
        assertEquals("https://example.org/t/2", v.wartend[0].link)
        assertEquals(1, v.laeufe.size)
        val l = v.laeufe[0]
        assertNull(l.link)
        assertEquals("fertig", l.ergebnis)
        assertEquals(listOf("input tap" to 3, "?" to 1), l.befehle)
    }

    @Test
    fun updateVergleichtVersionenNumerisch() {
        assertTrue(Update.neuer("0.10.0", "0.9.1"))
        assertTrue(Update.neuer("v0.4.1", "0.4"))
        assertFalse(Update.neuer("0.4.0", "0.4.0"))
        assertFalse(Update.neuer("0.3.9", "0.4.0"))
    }
}
