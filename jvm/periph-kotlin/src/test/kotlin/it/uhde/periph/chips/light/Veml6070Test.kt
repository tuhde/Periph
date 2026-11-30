package it.uhde.periph.chips.light

import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.MockConnection
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

class Veml6070Test {

    private fun cmds(c: MockConnection) = c.writes().map { it[0].toInt() and 0xFF }
    private fun last(c: MockConnection) = cmds(c).last()

    private fun queueUva(lsb: MockConnection, msb: MockConnection, v: Int) {
        msb.queueRead(byteArrayOf((v shr 8).toByte()))
        lsb.queueRead(byteArrayOf(v.toByte()))
    }

    class FakePin : InputPin {
        var handler: EdgeHandler? = null
        override fun onEdge(handler: EdgeHandler, trigger: EdgeTrigger) { this.handler = handler }
        override fun offEdge(handler: EdgeHandler) { if (this.handler === handler) this.handler = null }
        override fun isHigh() = true
        override fun close() {}
    }

    private val lsb = MockConnection()
    private val msb = MockConnection()
    private val ara = MockConnection()
    private val s = Veml6070Full(lsb, msb, ara)

    @Test
    fun minimalInitAndRead() {
        val l = MockConnection()
        val m = MockConnection()
        val d = Veml6070Minimal(l, m)
        assertTrue(l.writes().isEmpty() && m.writes().isEmpty())
        d.init()
        assertEquals(listOf(0x06), cmds(l))
        queueUva(l, m, 0x1234)
        assertEquals(0x1234, d.readUva())
        m.failNextReads(1)
        assertThrows(IOException::class.java) { d.readUva() }
        assertTrue(m.writes().isEmpty())
    }

    @Test
    fun fullInitIgnoresAraNack() {
        ara.failNextReads(1)
        s.init()
        assertEquals(listOf(0x06), cmds(lsb))
        assertEquals(0x06, s.command())
    }

    @Test
    fun integrationTime() {
        for ((f, c) in listOf(0.5 to 0x02, 1.0 to 0x06, 2.0 to 0x0A, 4.0 to 0x0E)) {
            s.setIntegrationTime(f)
            assertEquals(c, last(lsb))
            assertEquals(f, s.getIntegrationTime())
        }
        val n = lsb.writes().size
        assertThrows(IllegalArgumentException::class.java) { s.setIntegrationTime(3.0) }
        assertEquals(n, lsb.writes().size)
    }

    @Test
    fun refreshTimeAndIrradiance() {
        assertEquals(0.125, s.refreshTime(300.0), 1e-9)
        assertEquals(0.100, s.refreshTime(240.0), 1e-9)
        s.setIntegrationTime(4.0)
        assertEquals(1.0, s.refreshTime(600.0), 1e-9)
        s.setIntegrationTime(1.0)
        assertThrows(IllegalArgumentException::class.java) { s.refreshTime(0.0) }
        queueUva(lsb, msb, 100)
        assertEquals(5.0, s.readIrradiance(240.0), 1e-9)
        queueUva(lsb, msb, 100)
        assertEquals(4.0, s.readIrradiance(), 1e-9)
    }

    @Test
    fun shutdownWakeAndAck() {
        s.setIntegrationTime(2.0)
        s.shutdown()
        assertEquals(0x0B, last(lsb))
        s.wake()
        assertEquals(0x0A, last(lsb))
        s.setIntegrationTime(1.0)
        s.setAck(true)
        assertEquals(0x26, s.command())
        s.setAck(true, 145)
        assertEquals(0x36, s.command())
        s.setAck(false, 145)
        assertEquals(0x16, s.command())
        s.setAck(false)
        assertEquals(0x06, s.command())
        assertThrows(IllegalArgumentException::class.java) { s.setAck(true, 100) }
        s.enableInterrupt(145)
        assertEquals(0x36, last(lsb))
        s.disableInterrupt()
        assertEquals(0x16, last(lsb))
        lsb.failNextWrites(1, 0)
        assertThrows(IOException::class.java) { s.enableInterrupt() }
        assertEquals(0x16, s.command())
        cmds(lsb).forEach { assertEquals(0x02, it and 0xC2) }
    }

    @Test
    fun pollInterrupt() {
        ara.queueRead(byteArrayOf(0x71))
        assertEquals(1, s.pollInterrupt())
        ara.failNextReads(1)
        assertEquals(0, s.pollInterrupt())
        val noAra = Veml6070Full(MockConnection(), MockConnection())
        assertThrows(UnsupportedOperationException::class.java) { noAra.pollInterrupt() }
        assertThrows(UnsupportedOperationException::class.java) { noAra.onInterrupt({}) }
    }

    @Test
    fun interruptThroughPinAndPolling() {
        val got = CopyOnWriteArrayList<Int>()
        val pin = FakePin()
        s.onInterrupt({ got.add(it) }, pin)
        pin.handler!!.onEdge()
        ara.failNextReads(1)
        pin.handler!!.onEdge()
        assertEquals(listOf(1), got.toList())
        s.offInterrupt()
        assertNull(pin.handler)

        got.clear()
        s.onInterrupt({ got.add(it) }, null)
        Thread.sleep(50)
        s.offInterrupt()
        assertFalse(got.isEmpty())
    }
}
