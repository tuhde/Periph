package it.uhde.periph.chips.gas

import it.uhde.periph.connection.MockConnection
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import kotlin.math.floor

class Sgp30Test {

    companion object {
        fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

        fun words(vararg ws: Int) = ws.fold(ByteArray(0)) { acc, w -> acc + b(w shr 8, w, Sgp30Minimal.crc8(b(w shr 8, w))) }

        fun cmd(c: Int, vararg args: Int) = b(c shr 8, c) + words(*args)

        fun expect(c: MockConnection, vararg want: ByteArray) {
            assertEquals(want.size, c.writes().size, "write count")
            want.forEachIndexed { i, w -> assertArrayEquals(w, c.writes()[i], "write $i") }
            c.writes().clear()
        }

        /** Initialised driver whose sleeps are recorded in the returned list. */
        fun full(c: MockConnection): Pair<Sgp30Full, MutableList<Long>> {
            val waits = mutableListOf<Long>()
            val s = Sgp30Full(c)
            s.sleeper = { ms -> waits.add(ms) }
            assertTrue(c.writes().isEmpty())
            c.queueRead(words(0x0000, 0x0123, 0x4567))
            s.init()
            expect(c, cmd(0x3682), cmd(0x2003))
            assertEquals(listOf(1L, 10L), waits)
            waits.clear()
            return s to waits
        }
    }

    @Test
    fun crc() {
        assertEquals(0x92, Sgp30Minimal.crc8(b(0xBE, 0xEF)))
    }

    @Test
    fun readAndErrors() {
        val c = MockConnection()
        val (s, waits) = full(c)
        c.queueRead(words(400, 0))
        assertEquals(Sgp30Measurement(400, 0), s.read())
        expect(c, cmd(0x2008))
        assertEquals(listOf(12L), waits)
        c.queueRead(words(60000, 5))
        assertEquals(60000, s.readCo2eq())
        c.queueRead(words(400, 60000))
        assertEquals(60000, s.readTvoc())
        val bad = words(812, 1234)
        bad[5] = (bad[5].toInt() xor 0xFF).toByte()
        c.queueRead(bad)
        assertThrows(Sgp30Exception::class.java) { s.read() }
        c.queueRead(words(812))
        assertThrows(Sgp30Exception::class.java) { s.read() }
        c.writes().clear()
        c.queueRead(words(13600, 18200))
        assertEquals(Sgp30RawSignals(13600, 18200), s.readRaw())
        expect(c, cmd(0x2050))
    }

    @Test
    fun baselineSwapsOrder() {
        val c = MockConnection()
        val (s, _) = full(c)
        c.queueRead(words(0x8A3C, 0x91B2))
        val base = s.getBaseline()
        assertEquals(Sgp30Baseline(0x8A3C, 0x91B2), base)
        s.setBaseline(base.co2eq, base.tvoc)
        expect(c, cmd(0x2015), cmd(0x201E, 0x91B2, 0x8A3C))
        assertThrows(IllegalArgumentException::class.java) { s.setBaseline(0x10000, 0) }
    }

    @Test
    fun humidity() {
        val c = MockConnection()
        val (s, _) = full(c)
        s.setHumidity(15.5)
        s.setHumidity(0.0)
        s.setHumidity(11.57)
        s.setHumidity(255.996)
        expect(c, cmd(0x2061, 0x0F80), cmd(0x2061, 0), cmd(0x2061, 0x0B92), cmd(0x2061, 0xFFFF))
        assertThrows(IllegalArgumentException::class.java) { s.setHumidity(256.0) }
        assertThrows(IllegalArgumentException::class.java) { s.setHumidity(-1.0) }
        val ah = Sgp30Minimal.absoluteHumidity(50.0, 25.0)
        assertEquals(11.5, ah, 0.1)
        assertEquals(ah, s.setHumidityFromRh(50.0, 25.0), 1e-12)
        expect(c, cmd(0x2061, floor(ah * 256 + 0.5).toInt()))
    }

    @Test
    fun diagnosticsAndReset() {
        val c = MockConnection()
        val (s, waits) = full(c)
        s.initAirQuality()
        c.queueRead(words(0xD400))
        assertTrue(s.selfTest())
        c.queueRead(words(0))
        assertFalse(s.selfTest())
        assertEquals(220L, waits[1])
        c.queueRead(words(0x0020))
        assertEquals(0x0020, s.featureSet())
        c.queueRead(words(0x0000, 0x0123, 0x4567))
        assertEquals(0x000001234567L, s.serialId())
        c.queueRead(words(0xFFFF, 0xFFFF, 0xFFFF))
        assertEquals(0xFFFFFFFFFFFFL, s.serialId())
        expect(c, cmd(0x2003), cmd(0x2032), cmd(0x2032), cmd(0x202F), cmd(0x3682), cmd(0x3682))
        val gc = MockConnection()
        s.softReset(gc)
        expect(gc, b(0x06))
        expect(c, cmd(0x2003))
        assertThrows(Sgp30Exception::class.java) { s.softReset(null) }
    }

    @Test
    fun rawAccess() {
        val c = MockConnection()
        val (s, _) = full(c)
        c.queueRead(words(0xBEEF))
        assertEquals(0xBEEF, s.readWord(0x202F))
        s.writeCommand(0x2061, b(0xBE, 0xEF))
        s.writeCommand(0x2003)
        expect(c, cmd(0x202F), b(0x20, 0x61, 0xBE, 0xEF, 0x92), b(0x20, 0x03))
        assertThrows(IllegalArgumentException::class.java) { s.writeCommand(0x2061, b(1)) }
        assertThrows(IllegalArgumentException::class.java) { s.readWord(0x10000) }
    }
}
