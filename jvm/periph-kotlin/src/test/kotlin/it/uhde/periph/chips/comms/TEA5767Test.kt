package it.uhde.periph.chips.comms

import it.uhde.periph.connection.MockConnection
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TEA5767Test {

    // Bit constants mirrored from TEA5767Minimal's companion object (internal
    // there, re-declared here to build expected values).
    private val MUTE = 0x80
    private val SM = 0x40
    private val SUD = 0x80
    private val MS = 0x08
    private val MR = 0x04
    private val ML = 0x02
    private val STBY = 0x40
    private val BL = 0x20
    private val SMUTE = 0x08
    private val HCC = 0x04
    private val SNC = 0x02
    private val PLLREF = 0x80
    private val DTC = 0x40
    private val RF = 0x80
    private val BLF = 0x40
    private val STEREO = 0x80

    // Datasheet example: 100 MHz, high side, 32.768 kHz -> N = 12234 = 0x2FCA.
    private val INIT = intArrayOf(0x2F, 0xCA, 0x50, 0x1E, 0x00)
    private val INIT_UP = intArrayOf(0x2F, 0xCA, SUD or 0x50, 0x1E, 0x00)

    private fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    private fun status(pll: Int, rf: Boolean = true, blf: Boolean = false, stereo: Boolean = false,
                       ifCount: Int = 0x37, level: Int = 0) =
        b((if (rf) RF else 0) or (if (blf) BLF else 0) or ((pll shr 8) and 0x3F), pll and 0xFF,
            (if (stereo) STEREO else 0) or ifCount, level shl 4, 0)

    private fun withPll(w: IntArray, pll: Int): ByteArray {
        val o = w.clone()
        o[0] = (o[0] and 0xC0) or (pll shr 8)
        o[1] = pll and 0xFF
        return b(*o)
    }

    private class Fixture(val conn: MockConnection, val fm: TEA5767Full) {
        fun last(): ByteArray = conn.writes()[conn.writes().size - 1]
    }

    private fun make(): Fixture {
        val conn = MockConnection()
        conn.queueRead(status(0x2FCA))
        return Fixture(conn, TEA5767Full(conn))
    }

    @Test
    fun pllConversion() {
        assertEquals(12234, TEA5767Minimal.freqToPll(100.0, true, TEA5767Minimal.CLOCK_32K))
        assertEquals(10709, TEA5767Minimal.freqToPll(87.5, true, TEA5767Minimal.CLOCK_32K))
        assertEquals(12247, TEA5767Minimal.freqToPll(100.1, true, TEA5767Minimal.CLOCK_32K))
        assertEquals(8018, TEA5767Minimal.freqToPll(100.0, true, TEA5767Minimal.CLOCK_13M))
        assertEquals(12180, TEA5767Minimal.freqToPll(100.0, false, TEA5767Minimal.CLOCK_32K))
        assertEquals(101.1, TEA5767Minimal.pllToFreq(12369, true, TEA5767Minimal.CLOCK_32K), 1e-9)
    }

    @Test
    fun initAndFrequency() {
        val f = make()
        assertEquals(1, f.conn.writes().size)
        assertArrayEquals(b(*INIT), f.conn.writes()[0])
        f.conn.queueRead(status(0x2FCA))
        assertEquals(100.0, f.fm.frequency(), 1e-9)
        assertThrows(IllegalArgumentException::class.java) { TEA5767Minimal(MockConnection(), 75.0) }
    }

    @Test
    fun setFrequency() {
        val f = make()
        f.conn.queueRead(status(10709))
        f.fm.setFrequency(87.5)
        assertArrayEquals(withPll(INIT, 10709), f.last())
        val n = f.conn.writes().size
        assertThrows(IllegalArgumentException::class.java) { f.fm.setFrequency(110.0) }
        assertEquals(n, f.conn.writes().size)
    }

    @Test
    fun mute() {
        val f = make()
        f.fm.mute(true)
        assertArrayEquals(b(0x2F or MUTE, 0xCA, 0x50, 0x1E, 0x00), f.last())
        f.fm.mute(false)
        assertArrayEquals(b(*INIT), f.last())
    }

    @Test
    fun seekUpFound() {
        val f = make()
        f.conn.queueRead(status(12369))
        f.conn.queueRead(status(12369))
        val found = f.fm.seek(true)
        val start = 12247 // 100.1 MHz
        assertArrayEquals(b(SM or MUTE or (start shr 8), start and 0xFF, SUD or 0x50, 0x1E, 0x00), f.conn.writes()[1])
        assertArrayEquals(withPll(INIT_UP, 12369), f.conn.writes()[2])
        assertEquals(101.1, found!!, 1e-9)
    }

    @Test
    fun seekDown() {
        val f = make()
        f.conn.queueRead(status(12369))
        f.conn.queueRead(status(12369))
        f.fm.seek(false)
        val start = 12222 // 99.9 MHz
        assertArrayEquals(b(SM or MUTE or (start shr 8), start and 0xFF, 0x50, 0x1E, 0x00), f.conn.writes()[1])
    }

    @Test
    fun seekBandLimit() {
        val f = make()
        f.conn.queueRead(status(13211, blf = true))
        f.conn.queueRead(status(0x2FCA))
        assertNull(f.fm.seek(true))
        assertArrayEquals(b(*INIT_UP), f.last())
    }

    @Test
    fun seekKeepsMute() {
        val f = make()
        f.fm.mute(true)
        f.conn.queueRead(status(12369))
        f.conn.queueRead(status(12369))
        f.fm.seek(true)
        assertTrue(f.last()[0].toInt() and MUTE != 0)
    }

    @Test
    fun configureClocks() {
        val f = make()
        f.conn.queueRead(status(8018))
        f.fm.configure(TEA5767Full.BAND_US_EUROPE, TEA5767Full.CLOCK_13M, true,
            TEA5767Full.DE_EMPHASIS_50US, TEA5767Full.SSL_MID)
        assertArrayEquals(b(8018 shr 8, 8018 and 0xFF, 0x50, 0x0E, 0x00), f.last())
        f.conn.queueRead(status(8018))
        assertEquals(100.0, f.fm.frequency(), 1e-9)
        f.conn.queueRead(status(8018))
        f.fm.configure(TEA5767Full.BAND_US_EUROPE, TEA5767Full.CLOCK_6M5, true,
            TEA5767Full.DE_EMPHASIS_50US, TEA5767Full.SSL_MID)
        assertArrayEquals(b(8018 shr 8, 8018 and 0xFF, 0x50, 0x0E, PLLREF), f.last())
    }

    @Test
    fun configureLowSideJapan() {
        val f = make()
        f.conn.queueRead(status(12180))
        f.fm.configure(TEA5767Full.BAND_JAPAN, TEA5767Full.CLOCK_32K, false,
            TEA5767Full.DE_EMPHASIS_75US, TEA5767Full.SSL_HIGH)
        assertArrayEquals(b(12180 shr 8, 12180 and 0xFF, 0x60, 0x1E or BL, DTC), f.last())
        f.conn.queueRead(status(12180))
        assertEquals(100.0, f.fm.frequency(), 1e-9)
        val n = f.conn.writes().size
        assertThrows(IllegalArgumentException::class.java) { f.fm.configure(0, 0, true, 0, 0) }
        assertEquals(n, f.conn.writes().size)
    }

    @Test
    fun audioSetters() {
        val f = make()
        val w = INIT.clone()
        f.fm.setMono(true)
        w[2] = w[2] or MS
        assertArrayEquals(b(*w), f.last())
        f.fm.setChannelMute(true, false)
        w[2] = w[2] or ML
        assertArrayEquals(b(*w), f.last())
        f.fm.setChannelMute(false, true)
        w[2] = (w[2] and ML.inv()) or MR
        assertArrayEquals(b(*w), f.last())
        f.fm.setSoftMute(false)
        w[3] = w[3] and SMUTE.inv()
        assertArrayEquals(b(*w), f.last())
        f.fm.setHighCutControl(false)
        w[3] = w[3] and HCC.inv()
        assertArrayEquals(b(*w), f.last())
        f.fm.setStereoNoiseCancel(false)
        w[3] = w[3] and SNC.inv()
        assertArrayEquals(b(*w), f.last())
    }

    @Test
    fun portsAndIndicator() {
        val f = make()
        f.fm.setPort(1, true)
        assertArrayEquals(b(0x2F, 0xCA, 0x51, 0x1E, 0x00), f.last())
        f.fm.setPort(2, true)
        assertArrayEquals(b(0x2F, 0xCA, 0x51, 0x9E, 0x00), f.last())
        f.fm.setSearchIndicator(true)
        assertArrayEquals(b(0x2F, 0xCA, 0x51, 0x9F, 0x00), f.last())
        assertThrows(IllegalArgumentException::class.java) { f.fm.setPort(3, true) }
    }

    @Test
    fun standbyCycle() {
        val f = make()
        f.fm.standby(true)
        assertArrayEquals(b(0x2F, 0xCA, 0x50, 0x1E or STBY, 0x00), f.last())
        f.conn.queueRead(status(0x2FCA))
        f.fm.standby(false)
        assertArrayEquals(b(*INIT), f.last())
    }

    @Test
    fun statusAccessors() {
        val f = make()
        f.conn.queueRead(status(0x2FCA, rf = false))
        assertFalse(f.fm.isReady())
        f.conn.queueRead(status(0x2FCA, blf = true))
        assertTrue(f.fm.bandLimitReached())
        f.conn.queueRead(status(0x2FCA, stereo = true))
        assertTrue(f.fm.isStereo())
        f.conn.queueRead(status(0x2FCA, level = 11))
        assertEquals(11, f.fm.signalLevel())
        f.conn.queueRead(status(0x2FCA, ifCount = 0x36))
        assertEquals(0x36, f.fm.ifCounter())
        f.conn.queueRead(status(12369, stereo = true, ifCount = 0x38, level = 9))
        val s = f.fm.readStatus()
        assertEquals(101.1, s.frequencyMhz, 1e-9)
        assertTrue(s.ready)
        assertFalse(s.bandLimit)
        assertTrue(s.stereo)
        assertEquals(9, s.signalLevel)
        assertEquals(0x38, s.ifCounter)
    }
}
