package it.uhde.periph.chips.gas

import it.uhde.periph.connection.MockConnection
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class Sgp40Test {

    companion object {
        fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

        fun words(vararg ws: Int) = ws.fold(ByteArray(0)) { acc, w -> acc + b(w shr 8, w, Sgp40Minimal.crc8(b(w shr 8, w))) }

        fun cmd(c: Int, vararg args: Int) = b(c shr 8, c) + words(*args)

        val defaultCmd = cmd(0x260F, 0x8000, 0x6666)

        fun expect(c: MockConnection, vararg want: ByteArray) {
            assertEquals(want.size, c.writes().size, "write count")
            want.forEachIndexed { i, w -> assertArrayEquals(w, c.writes()[i], "write $i") }
            c.writes().clear()
        }

        /** Initialised driver whose sleeps are recorded in the returned list. */
        fun full(c: MockConnection): Pair<Sgp40Full, MutableList<Long>> {
            val waits = mutableListOf<Long>()
            val s = Sgp40Full(c)
            s.sleeper = { ms -> waits.add(ms) }
            assertTrue(c.writes().isEmpty())
            c.queueRead(words(0x0000, 0x0123, 0x4567))
            s.init()
            expect(c, cmd(0x3682))
            waits.clear()
            return s to waits
        }
    }

    @Test
    fun crc() {
        assertEquals(0x92, Sgp40Minimal.crc8(b(0xBE, 0xEF)))
        assertEquals(0xA2, Sgp40Minimal.crc8(b(0x80, 0x00)))
        assertEquals(0x93, Sgp40Minimal.crc8(b(0x66, 0x66)))
        assertEquals(0x81, Sgp40Minimal.crc8(b(0x00, 0x00)))
        assertEquals(0xAC, Sgp40Minimal.crc8(b(0xFF, 0xFF)))
    }

    @Test
    fun readAndErrors() {
        val c = MockConnection()
        val (s, waits) = full(c)
        c.queueRead(words(30000))
        assertEquals(Sgp40Measurement(30000, 0), s.read())
        expect(c, defaultCmd)
        assertEquals(listOf(30L), waits)
        val bad = words(31000)
        bad[2] = (bad[2].toInt() xor 0xFF).toByte()
        c.queueRead(bad)
        assertThrows(Sgp40Exception::class.java) { s.read() }
        c.queueRead(b(0x79, 0x18))
        assertThrows(Sgp40Exception::class.java) { s.read() }
    }

    @Test
    fun gasIndexAlgorithm() {
        val a = Sgp40GasIndexAlgorithm()
        repeat(46) { assertEquals(0, a.process(30000), "blackout $it") }
        repeat(300) {
            val v = a.process(30000)
            assertTrue(v in 1..500, "index $v")
        }
        val b = Sgp40GasIndexAlgorithm()
        repeat(1500) { b.process(30000) }
        val steady = b.process(30000)
        assertTrue(steady in 50..150, "steady state $steady")
        var drop = 0
        repeat(120) { drop = b.process(25000) }
        assertTrue(drop > steady, "a VOC event must raise the index")
        b.reset()
        assertEquals(0, b.process(30000))
    }

    @Test
    fun compensation() {
        val c = MockConnection()
        val (s, _) = full(c)
        c.queueRead(words(31000))
        s.readRaw()
        for ((rh, t) in listOf(50.0 to 25.0, 100.0 to 130.0, 0.0 to -45.0, 150.0 to 200.0, 45.0 to 22.5)) {
            c.queueRead(words(31000))
            s.readRaw(rh, t)
        }
        expect(c, defaultCmd, defaultCmd, cmd(0x260F, 0xFFFF, 0xFFFF), cmd(0x260F, 0, 0), cmd(0x260F, 0xFFFF, 0xFFFF),
            cmd(0x260F, 29491, 25278))
        s.setCompensation(45.0, 22.5)
        repeat(3) { c.queueRead(words(31000)) }
        s.readRaw()
        s.read()
        s.readVocIndex()
        val live = cmd(0x260F, 29491, 25278)
        expect(c, live, live, live)
        s.clearCompensation()
        c.queueRead(words(31000))
        s.readRaw()
        expect(c, defaultCmd)
    }

    @Test
    fun indexBlackoutAndReset() {
        val c = MockConnection()
        val (s, _) = full(c)
        repeat(46) {
            c.queueRead(words(30000))
            assertEquals(0, s.readVocIndex(), "blackout $it")
        }
        c.queueRead(words(30000))
        assertTrue(s.readVocIndex() in 1..500)
        c.queueRead(words(30000))
        assertTrue(s.readVocIndex(50.0, 25.0) in 1..500)
        s.resetAlgorithm()
        c.queueRead(words(30000))
        assertEquals(0, s.readVocIndex())
    }

    @Test
    fun diagnosticsAndReset() {
        val c = MockConnection()
        val (s, waits) = full(c)
        c.queueRead(words(0xD400))
        assertTrue(s.selfTest())
        assertEquals(320L, waits[0])
        c.queueRead(words(0x4B00))
        assertFalse(s.selfTest())
        c.queueRead(words(0xD4FF))
        assertTrue(s.selfTest())
        s.heaterOff()
        c.queueRead(words(0x0000, 0x0123, 0x4567))
        assertEquals(0x000001234567L, s.serialNumber())
        c.queueRead(words(0xFFFF, 0xFFFF, 0xFFFF))
        assertEquals(0xFFFFFFFFFFFFL, s.serialNumber())
        expect(c, cmd(0x280E), cmd(0x280E), cmd(0x280E), cmd(0x3615), cmd(0x3682), cmd(0x3682))
        val gc = MockConnection()
        s.softReset(gc)
        expect(gc, b(0x06))
        expect(c)
        assertThrows(Sgp40Exception::class.java) { s.softReset(null) }
    }

    @Test
    fun rawAccess() {
        val c = MockConnection()
        val (s, _) = full(c)
        c.queueRead(words(0xBEEF))
        assertEquals(0xBEEF, s.readWord(0x3682))
        s.writeCommand(0x260F, b(0xBE, 0xEF))
        s.writeCommand(0x3615)
        expect(c, cmd(0x3682), b(0x26, 0x0F, 0xBE, 0xEF, 0x92), b(0x36, 0x15))
        assertThrows(IllegalArgumentException::class.java) { s.writeCommand(0x260F, b(1)) }
        assertThrows(IllegalArgumentException::class.java) { s.readWord(0x10000) }
    }
}
