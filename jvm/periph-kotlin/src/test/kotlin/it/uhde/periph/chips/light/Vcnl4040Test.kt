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

class Vcnl4040Test {

    /** One 16-bit word per command code (low byte first on the bus); INT_FLAG clears on read. */
    class WordMock : MockConnection() {
        val words = mutableMapOf(0x0C to 0x0186)
        var pin: InputPin? = null

        fun word(cmd: Int): Int = words[cmd] ?: 0

        override fun read(reg: Int, length: Int): ByteArray {
            super.read(reg, length)
            val w = word(reg)
            if (reg == 0x0B) words[reg] = 0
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
            Vcnl4040Minimal.waitPercent = 0   // skip the waits
        }
    }

    @Test
    fun initSequence() {
        val m = WordMock()
        Vcnl4040Full(m)
        assertArrayEquals(byteArrayOf(0x0C), m.writes()[0])
        assertArrayEquals(byteArrayOf(0x03, 0x80.toByte(), 0x08), m.writes()[2])
        assertEquals(0x0000, m.word(0x00))
        assertEquals(0x0880, m.word(0x03))
        assertEquals(0x8000, m.word(0x04))
        val bad = WordMock().also { it.words[0x0C] = 0 }
        assertThrows(IOException::class.java) { Vcnl4040Minimal(bad) }
    }

    @Test
    fun dataConversion() {
        val m = WordMock()
        val d = Vcnl4040Full(m)
        m.words[0x08] = 0x1234
        m.words[0x09] = 1000
        m.words[0x0A] = 777
        assertEquals(0x1234, d.readProximity())
        assertEquals(100.0, d.readLux(), 1e-9)
        assertEquals(1000, d.readAls())
        assertEquals(777, d.readWhite())
        assertEquals(0.0125, Vcnl4040Minimal.alsSensitivity(640), 1e-12)
        assertEquals(6553.5, Vcnl4040Minimal.alsMaxRange(80), 1e-9)
        assertThrows(IllegalArgumentException::class.java) { Vcnl4040Minimal.alsSensitivity(100) }
    }

    @Test
    fun alsConfFields() {
        val m = WordMock()
        val d = Vcnl4040Full(m)
        m.words[0x00] = 0x000E
        d.setAlsIntegrationTime(320)
        assertEquals(0x008E, m.word(0x00))
        assertEquals(320, d.getAlsIntegrationTime())
        m.words[0x09] = 4000
        assertEquals(100.0, d.readLux(), 1e-9)
        d.setAlsPersistence(2)
        assertEquals(0x0086, m.word(0x00))
        d.alsDisable()
        assertEquals(0x0087, m.word(0x00))
        d.alsEnable()
        assertEquals(0x0086, m.word(0x00))
        assertThrows(IllegalArgumentException::class.java) { d.setAlsIntegrationTime(100) }
        assertThrows(IllegalArgumentException::class.java) { d.setAlsPersistence(3) }
        m.words[0x00] = 0x00C0
        assertEquals(640, d.getAlsIntegrationTime())
        d.setAlsThresholds(100, 50000)
        assertEquals(Pair(100, 50000), d.getAlsThresholds())
        assertThrows(IllegalArgumentException::class.java) { d.setAlsThresholds(0, 65536) }
    }

    @Test
    fun psConf12Fields() {
        val m = WordMock()
        val d = Vcnl4040Full(m)
        m.words[0x03] = 0x0B3E
        d.setPsDuty(40); assertEquals(0x0B3E, m.word(0x03))
        d.setPsDuty(320); assertEquals(0x0BFE, m.word(0x03))
        d.setPsIntegrationTime(1.5); assertEquals(0x0BF2, m.word(0x03))
        d.setPsIntegrationTime(8.0); assertEquals(0x0BFE, m.word(0x03))
        d.setPsPersistence(2); assertEquals(0x0BDE, m.word(0x03))
        d.setPsResolution(12); assertEquals(0x03DE, m.word(0x03))
        d.setPsResolution(16); assertEquals(0x0BDE, m.word(0x03))
        d.psDisable(); assertEquals(0x0BDF, m.word(0x03))
        d.psEnable(); assertEquals(0x0BDE, m.word(0x03))
        assertThrows(IllegalArgumentException::class.java) { d.setPsDuty(100) }
        assertThrows(IllegalArgumentException::class.java) { d.setPsIntegrationTime(5.0) }
        assertThrows(IllegalArgumentException::class.java) { d.setPsPersistence(5) }
        assertThrows(IllegalArgumentException::class.java) { d.setPsResolution(14) }
    }

    @Test
    fun psConf3MsFields() {
        val m = WordMock()
        val d = Vcnl4040Full(m)
        m.words[0x04] = 0x8719
        d.setPsMultiPulse(8); assertEquals(0x8779, m.word(0x04))
        d.setLedCurrent(75); assertEquals(0x8179, m.word(0x04))
        d.setWhiteChannel(true); assertEquals(0x0179, m.word(0x04))
        d.setWhiteChannel(false); assertEquals(0x8179, m.word(0x04))
        d.setPsSunlightCancel(false); assertEquals(0x8178, m.word(0x04))
        d.setPsSmartPersistence(false); assertEquals(0x8168, m.word(0x04))
        d.setPsActiveForce(false); assertEquals(0x8160, m.word(0x04))
        d.setPsLogicOutput(true); assertEquals(0xC160, m.word(0x04))
        d.setPsLogicOutput(false); assertEquals(0x8160, m.word(0x04))
        assertThrows(IllegalArgumentException::class.java) { d.setPsMultiPulse(3) }
        assertThrows(IllegalArgumentException::class.java) { d.setLedCurrent(60) }
    }

    @Test
    fun triggerAndThresholds() {
        val m = WordMock()
        val d = Vcnl4040Full(m)
        m.words[0x08] = 4321
        d.setPsActiveForce(true)
        assertEquals(4321, d.triggerPs())
        assertEquals(0x800C, m.word(0x04))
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
        val d = Vcnl4040Full(m)
        m.words[0x0B] = 0x7300
        assertEquals(0x0186, d.deviceId())
        assertEquals(0x73, d.status())
        assertEquals(0, d.status())
        m.words[0x00] = 0x0040
        m.words[0x03] = 0x0880
        d.enableInterrupt(Vcnl4040Minimal.SOURCE_ALS_HIGH); assertEquals(0x0042, m.word(0x00))
        d.enableInterrupt(Vcnl4040Minimal.SOURCE_PS_CLOSE); assertEquals(0x0980, m.word(0x03))
        d.enableInterrupt(Vcnl4040Minimal.SOURCE_PS_AWAY); assertEquals(0x0B80, m.word(0x03))
        d.disableInterrupt(Vcnl4040Minimal.SOURCE_PS_CLOSE); assertEquals(0x0A80, m.word(0x03))
        d.disableInterrupt(Vcnl4040Minimal.SOURCE_ALS_LOW or Vcnl4040Minimal.SOURCE_PS_AWAY)
        assertEquals(0x0040, m.word(0x00))
        assertEquals(0x0880, m.word(0x03))
        assertThrows(IllegalArgumentException::class.java) { d.enableInterrupt(0x04) }
        assertThrows(IllegalArgumentException::class.java) { d.enableInterrupt(0) }
        d.setPsLogicOutput(true)
        assertThrows(IllegalStateException::class.java) { d.enableInterrupt(Vcnl4040Minimal.SOURCE_ALS_LOW) }
        d.enableInterrupt(Vcnl4040Minimal.SOURCE_PS_CLOSE)
        assertEquals(0x0100, m.word(0x03) and 0x0100)
    }

    @Test
    fun interruptDelivery() {
        val m = WordMock()
        val pin = FakePin()
        m.pin = pin
        val d = Vcnl4040Full(m)
        m.words[0x0B] = 0x0200
        assertEquals(0x02, d.pollInterrupt())
        val got = mutableListOf<Int>()
        d.onInterrupt { got.add(it) }
        m.words[0x0B] = 0x1100
        pin.handler!!.onEdge()
        pin.handler!!.onEdge()
        assertEquals(listOf(0x11), got)
        d.offInterrupt()
        assertNull(pin.handler)
    }
}
