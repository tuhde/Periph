package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockConnection
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class PCF8577CTest {

    private fun b(vararg v: Int): ByteArray = ByteArray(v.size) { v[it].toByte() }
    private fun last(c: MockConnection): ByteArray = c.writes().let { it[it.size - 1] }

    @Test
    fun minimal() {
        val c = MockConnection()
        val lcd = PCF8577CMinimal(c)
        assertEquals(1, c.writes().size)
        assertArrayEquals(b(0x00, 0, 0, 0, 0), c.writes()[0])
        assertEquals(0x3A, PCF8577CMinimal.I2C_ADDRESS)

        lcd.writeSegments(0x80000001.toInt())
        assertArrayEquals(b(0x00, 0x01, 0x00, 0x00, 0x80), last(c))
        lcd.writeSegments(0x04030201)
        assertArrayEquals(b(0x00, 1, 2, 3, 4), last(c))
        lcd.clear()
        assertArrayEquals(b(0x00, 0, 0, 0, 0), last(c))
        lcd.setSegment(1)
        assertArrayEquals(b(0x00, 0x01, 0, 0, 0), last(c))
        lcd.setSegment(32)
        assertArrayEquals(b(0x00, 0x01, 0, 0, 0x80), last(c))
        lcd.setSegment(9)
        assertArrayEquals(b(0x00, 0x01, 0x01, 0, 0x80), last(c))
        lcd.setSegment(1, false)
        assertArrayEquals(b(0x00, 0x00, 0x01, 0, 0x80), last(c))
        val n = c.writes().size
        assertThrows(IllegalArgumentException::class.java) { lcd.setSegment(0) }
        assertThrows(IllegalArgumentException::class.java) { lcd.setSegment(33) }
        assertEquals(n, c.writes().size)

        lcd.writeRaw(b(0xAA))
        assertArrayEquals(b(0x00, 0xAA), last(c))
        lcd.setSegment(2)
        assertArrayEquals(b(0x00, 0xAA, 0x01, 0, 0x80), last(c))
        lcd.writeRaw(b(1, 2, 3, 4))
        assertArrayEquals(b(0x00, 1, 2, 3, 4), last(c))
        assertThrows(IllegalArgumentException::class.java) { lcd.writeRaw(ByteArray(0)) }
        assertThrows(IllegalArgumentException::class.java) { lcd.writeRaw(ByteArray(5)) }
        assertEquals(n + 3, c.writes().size)
    }

    @Test
    fun fullDirectBanksAndCascade() {
        val c = MockConnection()
        val lcd = PCF8577CFull(c)
        assertEquals(1, c.writes().size)
        lcd.writeSegments(3)
        assertArrayEquals(b(0x00, 0x03, 0, 0, 0), last(c))

        lcd.writeBank(1, 0x0000FF00)
        assertArrayEquals(b(0x01, 0x00, 0xFF, 0x00, 0x00), last(c))
        lcd.writeBank(0, 0x01020304)
        assertArrayEquals(b(0x00, 4, 3, 2, 1), last(c))
        assertThrows(IllegalArgumentException::class.java) { lcd.writeBank(2, 0) }

        var n = c.writes().size
        lcd.showBank(1)
        assertArrayEquals(b(0x40), last(c))
        assertEquals(n + 1, c.writes().size)
        lcd.writeBank(0, 0x11)
        assertArrayEquals(b(0x40, 0x11, 0, 0, 0), last(c))
        lcd.writeBank(1, 0x22)
        assertArrayEquals(b(0x41, 0x22, 0, 0, 0), last(c))
        lcd.setSegment(1)
        assertArrayEquals(b(0x41, 0x23, 0, 0, 0), last(c))
        lcd.showBank(0)
        assertArrayEquals(b(0x00), last(c))
        assertThrows(IllegalArgumentException::class.java) { lcd.showBank(2) }

        n = c.writes().size
        lcd.setSubaddress(5)
        assertEquals(n, c.writes().size)
        lcd.writeSegments(1)
        assertArrayEquals(b(0x28, 0x01, 0, 0, 0), last(c))
        lcd.showBank(1)
        assertArrayEquals(b(0x68), last(c))
        assertThrows(IllegalArgumentException::class.java) { lcd.setSubaddress(8) }
        assertThrows(IllegalArgumentException::class.java) { lcd.setSubaddress(-1) }
        lcd.setSubaddress(0)
        lcd.showBank(0)
        lcd.outputExpander(0xA5A5A5A5.toInt())
        assertArrayEquals(b(0x00, 0xA5, 0xA5, 0xA5, 0xA5), last(c))
    }

    @Test
    fun fullDuplexAndRaw() {
        val c = MockConnection()
        val lcd = PCF8577CFull(c)
        lcd.setMode(true)
        assertArrayEquals(b(0x80), last(c))
        lcd.writeDuplex(0x04030201, 0x08070605)
        assertArrayEquals(b(0x80, 0x01, 0x05, 0x02, 0x06, 0x03, 0x07, 0x04, 0x08), last(c))
        lcd.setSegmentDuplex(1, 2)
        assertArrayEquals(b(0x80, 0x01, 0x05, 0x02, 0x06, 0x03, 0x07, 0x04, 0x08), last(c))
        lcd.setSegmentDuplex(1, 2, false)
        assertArrayEquals(b(0x80, 0x01, 0x04, 0x02, 0x06, 0x03, 0x07, 0x04, 0x08), last(c))
        lcd.setSegmentDuplex(32, 1)
        assertArrayEquals(b(0x80, 0x01, 0x04, 0x02, 0x06, 0x03, 0x07, 0x84, 0x08), last(c))
        assertThrows(IllegalArgumentException::class.java) { lcd.setSegmentDuplex(1, 3) }
        assertThrows(IllegalArgumentException::class.java) { lcd.setSegmentDuplex(0, 1) }
        lcd.writeSegments(0x0F)
        assertArrayEquals(b(0x80, 0x0F, 0x04, 0x00, 0x06, 0x00, 0x07, 0x00, 0x08), last(c))
        lcd.writeBank(1, 0)
        assertArrayEquals(b(0x80, 0x0F, 0, 0, 0, 0, 0, 0, 0), last(c))
        lcd.setMode(false)
        assertArrayEquals(b(0x00), last(c))

        val d = MockConnection()
        val x = PCF8577CFull(d)
        x.writeDuplex(1, 2)
        assertEquals(3, d.writes().size)
        assertArrayEquals(b(0x00, 0x01, 0, 0, 0), d.writes()[1])
        assertArrayEquals(b(0x01, 0x02, 0, 0, 0), d.writes()[2])
        x.writeRawAt(0x13, b(1, 2, 3))
        assertArrayEquals(b(0x13, 1, 2, 3), last(d))
        x.showBank(1)
        x.writeRawAt(0x3F, b(0xFF))
        assertArrayEquals(b(0x7F, 0xFF), last(d))
        x.writeRawAt(0x08, ByteArray(0))
        assertArrayEquals(b(0x48), last(d))
        assertThrows(IllegalArgumentException::class.java) { x.writeRawAt(64, b(0)) }
    }
}
