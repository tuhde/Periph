package it.uhde.periph.chips.gas

import it.uhde.periph.connection.MockConnection
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer

class Sps30Test {

    companion object {
        fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

        /** Splits data into 2-byte words, each followed by its CRC. */
        fun words(data: ByteArray) = ByteArray(data.size / 2 * 3) { i ->
            val w = i / 3
            if (i % 3 < 2) data[2 * w + i % 3] else Sps30Minimal.crc8(data, 2 * w, 2).toByte()
        }

        fun ptr(p: Int, data: ByteArray = ByteArray(0)) = b(p shr 8, p) + words(data)

        fun string(s: String) = words(s.toByteArray(Charsets.US_ASCII).copyOf(32))

        fun measured(): ByteArray {
            val bb = ByteBuffer.allocate(40)
            floatArrayOf(1.5f, 2.25f, 3.0f, 4.75f, 10.0f, 12.5f, 13.0f, 13.5f, 14.0f, 0.5f).forEach { bb.putFloat(it) }
            return words(bb.array())
        }

        val READY = words(b(0x00, 0x01))
        val NOT_READY = words(b(0x00, 0x00))
        val START = b(0x00, 0x10, 0x03, 0x00, 0xAC)
        val MASS = Sps30Mass(1.5, 2.25, 3.0, 4.75)
        val NUMBER = Sps30NumberConcentration(10.0, 12.5, 13.0, 13.5, 14.0)

        fun expect(c: MockConnection, vararg want: ByteArray) {
            assertEquals(want.size, c.writes().size, "write count")
            want.forEachIndexed { i, w -> assertArrayEquals(w, c.writes()[i], "write $i") }
            c.writes().clear()
        }

        /** Initialised driver whose sleeps are recorded in the returned list. */
        fun full(c: MockConnection): Pair<Sps30Full, MutableList<Long>> {
            val waits = mutableListOf<Long>()
            val s = Sps30Full(c)
            s.sleeper = { ms -> waits.add(ms) }
            assertTrue(c.writes().isEmpty())
            c.queueRead(string("00080000"))
            s.init()
            expect(c, ptr(0xD025), START)
            assertEquals(listOf(20L), waits)
            waits.clear()
            return s to waits
        }
    }

    @Test
    fun crc() {
        assertEquals(0x92, Sps30Minimal.crc8(b(0xBE, 0xEF)))
        assertEquals(0xAC, Sps30Minimal.crc8(b(0x03, 0x00)))
        assertEquals(0x81, Sps30Minimal.crc8(b(0x00, 0x00)))
    }

    @Test
    fun read() {
        val c = MockConnection()
        val (s, waits) = full(c)
        c.queueRead(READY)
        c.queueRead(measured())
        assertEquals(MASS, s.read())
        expect(c, ptr(0x0202), ptr(0x0300))
        assertTrue(waits.isEmpty())
        c.queueRead(NOT_READY)
        c.queueRead(NOT_READY)
        c.queueRead(READY)
        c.queueRead(measured())
        s.read()
        expect(c, ptr(0x0202), ptr(0x0202), ptr(0x0202), ptr(0x0300))
        assertEquals(listOf(100L, 100L), waits)
    }

    @Test
    fun readErrors() {
        val c = MockConnection()
        val (s, waits) = full(c)
        repeat(40) { c.queueRead(NOT_READY) }
        assertThrows(Sps30Exception::class.java) { s.read() }
        assertEquals(4000L, waits.sum())
        val bad = measured()
        bad[58] = (bad[58].toInt() xor 0x01).toByte()
        c.queueRead(READY)
        c.queueRead(bad)
        assertThrows(Sps30Exception::class.java) { s.read() }
        c.queueRead(READY)
        c.queueRead(ByteArray(30))
        assertThrows(Sps30Exception::class.java) { s.read() }
    }

    @Test
    fun initCrcErrorDoesNotStart() {
        val c = MockConnection()
        val s = Sps30Full(c)
        s.sleeper = { }
        val bad = string("00080000")
        bad[2] = (bad[2].toInt() xor 0xFF).toByte()
        c.queueRead(bad)
        assertThrows(Sps30Exception::class.java) { s.init() }
        assertEquals(1, c.writes().size)
    }

    @Test
    fun readAllAndNumber() {
        val c = MockConnection()
        val (s, _) = full(c)
        c.queueRead(READY)
        c.queueRead(measured())
        assertEquals(Sps30Measurement(MASS, NUMBER, 0.5), s.readAll())
        c.queueRead(READY)
        c.queueRead(measured())
        assertEquals(NUMBER, s.readNumberConcentration())
    }

    @Test
    fun dataReady() {
        val c = MockConnection()
        val (s, _) = full(c)
        c.queueRead(READY)
        c.queueRead(NOT_READY)
        c.queueRead(words(b(0x01, 0x00)))
        assertTrue(s.dataReady())
        assertFalse(s.dataReady())
        assertFalse(s.dataReady())
        expect(c, ptr(0x0202), ptr(0x0202), ptr(0x0202))
    }

    @Test
    fun startStop() {
        val c = MockConnection()
        val (s, waits) = full(c)
        s.stop()
        s.start()
        expect(c, ptr(0x0104), START)
        assertEquals(listOf(20L, 20L), waits)
    }

    @Test
    fun cleaningInterval() {
        val c = MockConnection()
        val (s, _) = full(c)
        s.setCleaningInterval(345600)
        s.setCleaningInterval(0xFFFFFFFFL)
        s.setCleaningInterval(0)
        expect(c, ptr(0x8004, b(0x00, 0x05, 0x46, 0x00)), ptr(0x8004, b(0xFF, 0xFF, 0xFF, 0xFF)), ptr(0x8004, b(0, 0, 0, 0)))
        assertThrows(IllegalArgumentException::class.java) { s.setCleaningInterval(1L shl 32) }
        assertThrows(IllegalArgumentException::class.java) { s.setCleaningInterval(-1) }
        c.queueRead(words(b(0x00, 0x09, 0x3A, 0x80)))
        assertEquals(604800L, s.getCleaningInterval())
        c.queueRead(words(b(0xFF, 0xFF, 0xFF, 0xFF)))
        assertEquals(0xFFFFFFFFL, s.getCleaningInterval())
        expect(c, ptr(0x8004), ptr(0x8004))
    }

    @Test
    fun fanCleaningAndReset() {
        val c = MockConnection()
        val (s, waits) = full(c)
        s.startFanCleaning()
        s.reset()
        expect(c, ptr(0x5607), ptr(0xD304))
        assertEquals(listOf(10000L, 100L), waits)
    }

    @Test
    fun identity() {
        val c = MockConnection()
        val (s, _) = full(c)
        c.queueRead(string("00080000"))
        c.queueRead(string("AB12CD34EF56GH78"))
        c.queueRead(words("X".repeat(32).toByteArray(Charsets.US_ASCII)))
        assertEquals("00080000", s.articleCode())
        assertEquals("AB12CD34EF56GH78", s.serialNumber())
        assertEquals("X".repeat(32), s.serialNumber())
        expect(c, ptr(0xD025), ptr(0xD033), ptr(0xD033))
    }

    @Test
    fun raw() {
        val c = MockConnection()
        val (s, _) = full(c)
        c.queueRead(words(b(0xBE, 0xEF)))
        assertArrayEquals(b(0xBE, 0xEF), s.readWord(0x0202))
        c.queueRead(b(0xBE, 0xEF, 0x00))
        assertThrows(Sps30Exception::class.java) { s.readWord(0x0202) }
        assertThrows(IllegalArgumentException::class.java) { s.readWord(0x10000) }
        s.writeCommand(0x0010, b(0x03, 0x00))
        s.writeCommand(0x0104)
        assertThrows(IllegalArgumentException::class.java) { s.writeCommand(0x0010, b(0x03)) }
        expect(c, ptr(0x0202), ptr(0x0202), START, b(0x01, 0x04))
    }
}
