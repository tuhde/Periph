package it.uhde.periph.chips.comms

import it.uhde.periph.connection.Connection
import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.OutputPin
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

/** SX1272 register model: the write bit is bit 7 of the address byte. */
private class Sx1272Radio : Connection {
    val regs = IntArray(128)
    var fifo = ByteArray(0)
    val log = mutableListOf<IntArray>()
    var rxPacket: ByteArray? = null
    var rxCrcError = false
    var txNeverDone = false
    var cadDetect = false
    var pin: InputPin? = null

    init {
        regs[0x42] = 0x22
        regs[0x31] = 0xC3
    }

    fun last(reg: Int): Int = log.lastOrNull { it[0] == reg }?.get(1) ?: -1
    fun wrote(reg: Int, v: Int): Boolean = log.any { it[0] == reg && it[1] == v }

    fun deliver() {
        fifo = rxPacket!!.copyOf()
        regs[0x10] = 0
        regs[0x13] = rxPacket!!.size
        regs[0x12] = regs[0x12] or 0x40 or (if (rxCrcError) 0x20 else 0)
    }

    override fun write(data: ByteArray) {
        val reg = data[0].toInt() and 0x7F
        if (reg == 0x00) {
            fifo = data.copyOfRange(1, data.size)
            return
        }
        val v = data[1].toInt() and 0xFF
        log.add(intArrayOf(reg, v))
        if (reg == 0x12) {
            regs[0x12] = regs[0x12] and v.inv()
            return
        }
        regs[reg] = v
        if (reg == 0x01) {
            when (v and 0x07) {
                0x03 -> if (!txNeverDone) regs[0x12] = regs[0x12] or 0x08
                0x05, 0x06 -> if (rxPacket != null) deliver() else if ((v and 0x07) == 0x06) regs[0x12] = regs[0x12] or 0x80
                0x07 -> regs[0x12] = regs[0x12] or 0x04 or (if (cadDetect) 0x01 else 0)
            }
        }
    }

    override fun read(n: Int): ByteArray = ByteArray(n)

    override fun writeRead(data: ByteArray, n: Int): ByteArray {
        val reg = data[0].toInt() and 0x7F
        return ByteArray(n) { i ->
            (if (reg == 0) (if (i < fifo.size) fifo[i].toInt() else 0) else regs[reg + i]).toByte()
        }
    }

    override fun enable() {}
    override fun disable() {}
    override fun isEnabled(): Boolean = true
    override fun intPin(): InputPin? = pin
    override fun enPin(): OutputPin? = null
    override fun close() {}
}

private class Sx1272FakeInPin : InputPin {
    val handlers = CopyOnWriteArrayList<EdgeHandler>()
    @Volatile var level = false
    override fun onEdge(handler: EdgeHandler, trigger: EdgeTrigger) { handlers.add(handler) }
    override fun offEdge(handler: EdgeHandler) { handlers.remove(handler) }
    override fun isHigh(): Boolean = level
    override fun close() {}
    fun fire() { handlers.forEach { it.onEdge() } }
}

private class Sx1272FakeOutPin : OutputPin {
    val calls = mutableListOf<Boolean>()
    override fun set(high: Boolean) { calls.add(high) }
    override fun close() {}
}

class SX1272Test {

    private fun full(r: Sx1272Radio) = SX1272Full(r, 868_000_000L, true)

    @Test
    fun initWritesSx1272RegisterMap() {
        val r = Sx1272Radio()
        SX1272Minimal(r, 868_000_000L, true)
        assertEquals(0xD9, r.last(0x06))
        assertEquals(0x00, r.last(0x07))
        assertEquals(0x0A, r.last(0x1D))
        assertEquals(0x74, r.last(0x1E))
        assertEquals(-1, r.last(0x26))
        assertEquals(0x8F, r.last(0x09))
        assertEquals(0x84, r.last(0x5A))
        assertEquals(0x43, r.last(0x31))
        assertEquals(0x27, r.last(0x33))
        assertEquals(0x1D, r.last(0x3B))
        assertEquals(0x81, r.last(0x01))

        val r2 = Sx1272Radio()
        SX1272Minimal(r2, 915_000_000L, false)
        assertEquals(0xE4, r2.last(0x06))
        assertEquals(0xC0, r2.last(0x07))
        assertEquals(0x0F, r2.last(0x09))

        val bad = Sx1272Radio().also { it.regs[0x42] = 0x12 }
        assertThrows(IOException::class.java) { SX1272Minimal(bad, 868_000_000L, true) }
        assertThrows(IllegalArgumentException::class.java) { SX1272Minimal(Sx1272Radio(), 433_000_000L, true) }
        assertThrows(IllegalArgumentException::class.java) { SX1272Minimal(Sx1272Radio(), 1_100_000_000L, true) }
    }

    @Test
    fun sendAndReceive() {
        val r = Sx1272Radio()
        val m = SX1272Minimal(r, 868_000_000L, true)
        r.log.clear()
        m.send("hello".toByteArray())
        assertArrayEquals("hello".toByteArray(), r.fifo)
        assertEquals(5, r.last(0x22))
        assertEquals(0x40, r.last(0x40))
        assertTrue(r.wrote(0x01, 0x83))
        assertEquals(0x81, r.last(0x01))
        assertThrows(IllegalArgumentException::class.java) { m.send(ByteArray(0)) }
        assertThrows(IllegalArgumentException::class.java) { m.send(ByteArray(256)) }
        r.txNeverDone = true
        assertThrows(IOException::class.java) { m.send(byteArrayOf(1)) }
        assertEquals(0x81, r.last(0x01))

        r.rxPacket = byteArrayOf(1, 2, 3)
        assertArrayEquals(byteArrayOf(1, 2, 3), m.receive(500))
        r.rxCrcError = true
        assertNull(m.receive(500))
        r.rxPacket = null
        assertNull(m.receive(100))
        assertEquals(98, r.last(0x1F))
        m.receive(1)
        assertEquals(4, r.last(0x1F))
        m.receive(5000)
        assertEquals(0x77, r.last(0x1E))
        assertEquals(0xFF, r.last(0x1F))
    }

    @Test
    fun configure() {
        val r = Sx1272Radio()
        val f = full(r)
        f.configure(12, 125, 8, false, 0)
        assertEquals((4 shl 3) or 0x01, r.last(0x1D))
        assertEquals(12, r.last(0x1E) shr 4)
        f.configure(7, 500, 6, true, 0)
        assertEquals((2 shl 6) or (2 shl 3) or 0x02, r.last(0x1D))
        f.configure(12, 250, 5, true, 0)
        assertEquals(1, r.last(0x1D) and 1)
        f.configure(12, 500, 5, true, 0)
        assertEquals(0, r.last(0x1D) and 1)
        f.configure(10, 125, 5, true, 0)
        assertEquals(0, r.last(0x1D) and 1)
        assertThrows(IllegalArgumentException::class.java) { f.configure(7, 62, 5, true, 0) }
        assertThrows(IllegalArgumentException::class.java) { f.configure(13, 125, 5, true, 0) }
        assertThrows(IllegalArgumentException::class.java) { f.configure(7, 125, 9, true, 0) }
        assertThrows(IllegalArgumentException::class.java) { f.configure(6, 125, 5, true, 0) }
        f.configure(6, 125, 5, true, 10)
        assertEquals(0x04, r.last(0x1D) and 0x04)
        assertEquals(5, r.last(0x31) and 7)
        assertEquals(0x0C, r.last(0x37))
        assertEquals(10, r.last(0x22))
        assertThrows(IllegalArgumentException::class.java) { f.send("abc".toByteArray()) }
        f.send(ByteArray(10))
        f.configure(7, 125, 5, true, 0)
        assertEquals(3, r.last(0x31) and 7)
        assertEquals(0x0A, r.last(0x37))

        val f3 = SX1273Full(Sx1272Radio(), 868_000_000L, true)
        assertThrows(IllegalArgumentException::class.java) { f3.configure(10, 125, 5, true, 0) }
        f3.configure(9, 125, 5, true, 0)
    }

    @Test
    fun powerFrequencyIqAndTiming() {
        val r = Sx1272Radio()
        val f = full(r)
        assertEquals(0.041216, f.timeOnAir(10), 1e-9)
        f.configure(12, 125, 5, true, 0)
        assertEquals(0.991232, f.timeOnAir(10), 1e-9)
        f.setPreambleLength(0x1234)
        assertEquals(0x12, r.last(0x20))
        assertEquals(0x34, r.last(0x21))
        assertThrows(IllegalArgumentException::class.java) { f.setPreambleLength(5) }
        f.setFrequency(915_000_000L)
        assertEquals(0xE4, r.last(0x06))
        assertThrows(IllegalArgumentException::class.java) { f.setFrequency(100_000_000L) }
        f.setTxPower(20, null)
        assertEquals(0x87, r.last(0x5A))
        assertEquals(0x3B, r.last(0x0B))
        assertEquals(0x8F, r.last(0x09))
        f.setTxPower(19, null)
        assertEquals(0x84, r.last(0x5A))
        f.setTxPower(0, null)
        assertEquals(0x80, r.last(0x09))
        f.setTxPower(10, false)
        assertEquals(0x0B, r.last(0x09))
        f.setTxPower(30, null)
        assertEquals(0x0F, r.last(0x09))
        f.setSyncWord(0x34)
        assertEquals(0x34, r.last(0x39))
        f.setInvertIq(true, false)
        assertEquals(0x67, r.last(0x33))
        assertEquals(0x19, r.last(0x3B))
        f.setInvertIq(false, true)
        assertEquals(0x26, r.last(0x33))
        f.setInvertIq(false, false)
        assertEquals(0x27, r.last(0x33))
        assertEquals(0x1D, r.last(0x3B))
        f.sleep()
        assertEquals(0x80, r.last(0x01))
        f.standby()
        assertEquals(0x81, r.last(0x01))
        assertEquals(0x22, f.version())
    }

    @Test
    fun linkQualityCadAndContinuous() {
        val r = Sx1272Radio()
        val f = full(r)
        r.regs[0x1B] = 60
        assertEquals(-79.0f, f.rssi())
        r.regs[0x1A] = 100
        r.regs[0x19] = 20
        assertEquals(5.0f, f.lastPacketSnr())
        assertEquals(-39.0f, f.lastPacketRssi())
        r.regs[0x19] = 0xF0
        assertEquals(-4.0f, f.lastPacketSnr())
        assertEquals(-43.0f, f.lastPacketRssi())
        assertFalse(f.channelActive())
        assertTrue(r.wrote(0x40, 0x80))
        r.cadDetect = true
        assertTrue(f.channelActive())

        f.receiveContinuous()
        assertEquals(0x85, r.last(0x01))
        assertNull(f.readPacket())
        r.rxPacket = "abc".toByteArray()
        r.deliver()
        assertArrayEquals("abc".toByteArray(), f.readPacket())
        r.deliver()
        assertTrue((f.pollInterrupt() and SX1272Minimal.SOURCE_RX_DONE) != 0)
        assertEquals(0, r.regs[0x12])
        assertArrayEquals("abc".toByteArray(), f.readPacket())
        assertNull(f.readPacket())
        r.rxCrcError = true
        r.deliver()
        assertTrue((f.pollInterrupt() and SX1272Minimal.SOURCE_PAYLOAD_CRC_ERROR) != 0)
        assertNull(f.readPacket())
        f.stopReceive()
        assertEquals(0x81, r.last(0x01))
    }

    @Test
    fun interruptAndReset() {
        val pin = Sx1272FakeInPin()
        val r = Sx1272Radio().also { it.pin = pin }
        val f = full(r)
        r.rxPacket = "xyz".toByteArray()
        pin.level = true
        assertArrayEquals("xyz".toByteArray(), f.receive(500, true))
        r.rxPacket = null
        pin.level = false
        assertNull(f.receive(50, true))
        assertThrows(IllegalStateException::class.java) { full(Sx1272Radio()).receive(10, true) }

        val seen = mutableListOf<Int>()
        f.onInterrupt { seen.add(it) }
        assertEquals(1, pin.handlers.size)
        r.regs[0x12] = 0x08
        pin.fire()
        assertEquals(listOf(0x08), seen)
        f.offInterrupt()
        assertEquals(0, pin.handlers.size)

        val out = Sx1272FakeOutPin()
        val f2 = SX1272Full(Sx1272Radio(), 868_000_000L, true, out)
        assertEquals(listOf(true, false), out.calls)
        f2.reset()
        assertEquals(listOf(true, false, true, false), out.calls)
        assertThrows(IllegalStateException::class.java) { full(Sx1272Radio()).reset() }
    }
}
