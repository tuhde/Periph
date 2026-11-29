package it.uhde.periph.chips.light

import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.MockConnection
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import java.io.IOException

class Vcnl4200Test {

    /** One 16-bit word per command code (low byte first on the bus); INT_FLAG clears on read. */
    class WordMock : MockConnection() {
        val words = mutableMapOf(0x0E to 0x1058)
        var pin: InputPin? = null

        fun word(cmd: Int): Int = words[cmd] ?: 0

        override fun read(reg: Int, length: Int): ByteArray {
            super.read(reg, length)
            val w = word(reg)
            if (reg == 0x0D) words[reg] = 0
            return byteArrayOf(w.toByte(), (w shr 8).toByte())
        }

        override fun write(reg: Int, data: ByteArray) {
            super.write(reg, data)
            words[reg] = (data[0].toInt() and 0xFF) or ((data[1].toInt() and 0xFF) shl 8)
        }

        override fun intPin(): InputPin? = pin
    }

    class FakePin : InputPin {
        var handler: EdgeHandler? = null
        override fun isHigh(): Boolean = true
        override fun onEdge(handler: EdgeHandler, trigger: EdgeTrigger) { this.handler = handler }
        override fun offEdge(handler: EdgeHandler) { this.handler = null }
        override fun close() {}
    }

    companion object {
        @BeforeAll
        @JvmStatic
        fun noWait() {
            Vcnl4200Minimal.waitPercent = 0   // skip the waits
        }
    }

    @Test
    fun initSequence() {
        val m = WordMock()
        Vcnl4200Full(m)
        assertArrayEquals(byteArrayOf(0x0E), m.writes()[0])
        assertArrayEquals(byteArrayOf(0x03, 0x00, 0x08), m.writes()[2])
        assertArrayEquals(byteArrayOf(0x00, 0x00, 0x01), m.writes()[1])
        assertEquals(0x0100, m.word(0x00))
        assertEquals(0x0800, m.word(0x03))
        assertEquals(0x0000, m.word(0x04))
        val bad = WordMock().also { it.words[0x0E] = 0x0186 }
        assertThrows(IOException::class.java) { Vcnl4200Minimal(bad) }
        Vcnl4200Minimal(WordMock().also { it.words[0x0E] = 0x1358 })
    }

    @Test
    fun dataConversion() {
        val m = WordMock()
        val d = Vcnl4200Full(m)
        m.words[0x08] = 0x1234
        m.words[0x09] = 1000
        m.words[0x0A] = 777
        assertEquals(0x1234, d.readProximity())
        assertEquals(24.0, d.readLux(), 1e-9)
        assertEquals(1000, d.readAls())
        assertEquals(777, d.readWhite())
        assertEquals(0.003, Vcnl4200Minimal.alsSensitivity(400), 1e-12)
        assertEquals(1573.0, Vcnl4200Minimal.alsMaxRange(50), 1e-9)
        assertEquals(197.0, Vcnl4200Minimal.alsMaxRange(400), 1e-9)
        assertThrows(IllegalArgumentException::class.java) { Vcnl4200Minimal.alsSensitivity(80) }
        assertThrows(IllegalArgumentException::class.java) { Vcnl4200Minimal.alsMaxRange(80) }
    }

    @Test
    fun alsConfFields() {
        val m = WordMock()
        val d = Vcnl4200Full(m)
        m.words[0x00] = 0x012E
        d.setAlsIntegrationTime(200)
        assertEquals(0x01AE, m.word(0x00))
        assertEquals(200, d.getAlsIntegrationTime())
        m.words[0x09] = 4000
        assertEquals(24.0, d.readLux(), 1e-9)
        d.setAlsPersistence(2)
        assertEquals(0x01A6, m.word(0x00))
        d.alsDisable()
        assertEquals(0x01A7, m.word(0x00))
        d.alsEnable()
        assertEquals(0x01A6, m.word(0x00))
        d.setAlsInterruptChannel(false)
        assertEquals(0x0186, m.word(0x00))
        d.setAlsInterruptChannel(true)
        assertEquals(0x01A6, m.word(0x00))
        assertThrows(IllegalArgumentException::class.java) { d.setAlsIntegrationTime(80) }
        assertThrows(IllegalArgumentException::class.java) { d.setAlsPersistence(3) }
        m.words[0x00] = 0x01C0
        assertEquals(400, d.getAlsIntegrationTime())
        d.setAlsThresholds(100, 50000)
        assertEquals(Pair(100, 50000), d.getAlsThresholds())
        assertThrows(IllegalArgumentException::class.java) { d.setAlsThresholds(0, 65536) }
    }

    @Test
    fun psConf12Fields() {
        val m = WordMock()
        val d = Vcnl4200Full(m)
        m.words[0x03] = 0x0B3A
        d.setPsDuty(160); assertEquals(0x0B3A, m.word(0x03))
        d.setPsDuty(1280); assertEquals(0x0BFA, m.word(0x03))
        d.setPsIntegrationTime(1.5); assertEquals(0x0BF2, m.word(0x03))
        d.setPsIntegrationTime(9.0); assertEquals(0x0BFA, m.word(0x03))
        d.setPsPersistence(2); assertEquals(0x0BDA, m.word(0x03))
        d.setPsResolution(12); assertEquals(0x03DA, m.word(0x03))
        d.setPsResolution(16); assertEquals(0x0BDA, m.word(0x03))
        d.psDisable(); assertEquals(0x0BDB, m.word(0x03))
        d.psEnable(); assertEquals(0x0BDA, m.word(0x03))
        assertThrows(IllegalArgumentException::class.java) { d.setPsDuty(40) }
        assertThrows(IllegalArgumentException::class.java) { d.setPsIntegrationTime(2.5) }
        assertThrows(IllegalArgumentException::class.java) { d.setPsPersistence(5) }
        assertThrows(IllegalArgumentException::class.java) { d.setPsResolution(14) }
    }

    @Test
    fun psConf3MsFields() {
        val m = WordMock()
        val d = Vcnl4200Full(m)
        m.words[0x04] = 0x1F1B
        d.setPsMultiPulse(8); assertEquals(0x1F7B, m.word(0x04))
        d.setLedCurrent(75); assertEquals(0x197B, m.word(0x04))
        d.setPsSunlight(false); assertEquals(0x0178, m.word(0x04))
        d.setPsSunlight(true, true, true, true); assertEquals(0x197B, m.word(0x04))
        d.setPsSunlight(true, outputFF = true); assertEquals(0x0979, m.word(0x04))
        d.setPsSmartPersistence(false); assertEquals(0x0969, m.word(0x04))
        d.setPsActiveForce(false); assertEquals(0x0961, m.word(0x04))
        d.setPsLogicOutput(true); assertEquals(0x2961, m.word(0x04))
        d.setPsLogicOutput(false); assertEquals(0x0961, m.word(0x04))
        assertThrows(IllegalArgumentException::class.java) { d.setPsMultiPulse(3) }
        assertThrows(IllegalArgumentException::class.java) { d.setLedCurrent(60) }
    }

    @Test
    fun triggerAndThresholds() {
        val m = WordMock()
        val d = Vcnl4200Full(m)
        m.words[0x08] = 4321
        d.setPsActiveForce(true)
        assertEquals(4321, d.triggerPs())
        assertEquals(0x000C, m.word(0x04))
        d.setPsThresholds(300, 60000)
        assertEquals(Pair(300, 60000), d.getPsThresholds())
        d.setPsResolution(12)
        assertThrows(IllegalArgumentException::class.java) { d.setPsThresholds(0, 4096) }
        d.setPsThresholds(0, 4095)
        assertEquals(4095, m.word(0x07))
        d.setPsCancellation(0xABCD)
        assertArrayEquals(byteArrayOf(0x05, 0xCD.toByte(), 0xAB.toByte()), m.writes().last())
    }

    @Test
    fun statusAndInterrupts() {
        val m = WordMock()
        val d = Vcnl4200Full(m)
        m.words[0x0D] = 0xF300
        assertEquals(0x1058, d.deviceId())
        assertEquals(0xF3, d.status())
        assertEquals(0, d.status())
        assertEquals(0x80, Vcnl4200Minimal.FLAG_PS_SATURATED)
        assertEquals(0x40, Vcnl4200Minimal.FLAG_SUNLIGHT_PROTECT)
        m.words[0x00] = 0x0140
        m.words[0x03] = 0x0800
        d.enableInterrupt(Vcnl4200Minimal.SOURCE_ALS_HIGH); assertEquals(0x0142, m.word(0x00))
        d.enableInterrupt(Vcnl4200Minimal.SOURCE_PS_CLOSE); assertEquals(0x0900, m.word(0x03))
        d.enableInterrupt(Vcnl4200Minimal.SOURCE_PS_AWAY); assertEquals(0x0B00, m.word(0x03))
        d.disableInterrupt(Vcnl4200Minimal.SOURCE_PS_CLOSE); assertEquals(0x0A00, m.word(0x03))
        d.disableInterrupt(Vcnl4200Minimal.SOURCE_ALS_LOW or Vcnl4200Minimal.SOURCE_PS_AWAY)
        assertEquals(0x0140, m.word(0x00))
        assertEquals(0x0800, m.word(0x03))
        assertThrows(IllegalArgumentException::class.java) { d.enableInterrupt(0x04) }
        assertThrows(IllegalArgumentException::class.java) { d.enableInterrupt(0) }
        d.setPsLogicOutput(true)
        assertThrows(IllegalStateException::class.java) { d.enableInterrupt(Vcnl4200Minimal.SOURCE_ALS_LOW) }
        d.enableInterrupt(Vcnl4200Minimal.SOURCE_PS_CLOSE)
        assertEquals(0x0100, m.word(0x03) and 0x0100)
    }

    @Test
    fun interruptDelivery() {
        val m = WordMock()
        val pin = FakePin()
        m.pin = pin
        val d = Vcnl4200Full(m)
        m.words[0x0D] = 0x0200
        assertEquals(0x02, d.pollInterrupt())
        val got = mutableListOf<Int>()
        d.onInterrupt { got.add(it) }
        m.words[0x0D] = 0x1100
        pin.handler!!.onEdge()
        pin.handler!!.onEdge()
        assertEquals(listOf(0x11), got)
        d.offInterrupt()
        assertNull(pin.handler)
    }
}
