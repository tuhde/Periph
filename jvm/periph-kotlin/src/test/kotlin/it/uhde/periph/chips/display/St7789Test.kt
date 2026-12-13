package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockDisplayConnection
import it.uhde.periph.connection.WireMode
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class St7789Test {

    /** Events recorded while running [action]. */
    private fun drawn(m: MockDisplayConnection, action: () -> Unit): List<String> {
        m.events().clear()
        action()
        return m.events().toList()
    }

    private fun dataBytes(events: List<String>) = events.filter { it.startsWith("data:") }.sumOf { (it.length - 5) / 2 }

    private fun rejects(action: () -> Unit) {
        assertThrows(IllegalArgumentException::class.java) { action() }
    }

    @Test
    fun initSequence() {
        val m = MockDisplayConnection()
        val d = St7789Minimal(m)
        assertEquals(
            listOf("backlight:false", "reset", "delay:120", "command:01:", "delay:120", "command:11:", "delay:120",
                "command:3a:55", "command:36:00", "command:21:", "command:13:", "command:2a:000000ef",
                "command:2b:0000013f", "beginWrite:2c"),
            m.events().take(14),
        )
        assertEquals(240 * 320 * 2, dataBytes(m.events()))
        assertEquals(listOf("endWrite", "command:29:", "backlight:true"), m.events().takeLast(3))
        assertEquals(240, d.width())
        assertEquals(320, d.height())
    }

    @Test
    fun geometry() {
        val cases = mapOf(
            (135 to 240) to listOf(listOf(135, 240, 52, 40), listOf(240, 135, 40, 53), listOf(135, 240, 53, 40), listOf(240, 135, 40, 52)),
            (240 to 240) to listOf(listOf(240, 240, 0, 0), listOf(240, 240, 0, 0), listOf(240, 240, 0, 80), listOf(240, 240, 80, 0)),
            (240 to 280) to listOf(listOf(240, 280, 0, 20), listOf(280, 240, 20, 0), listOf(240, 280, 0, 20), listOf(280, 240, 20, 0)),
        )
        for ((size, want) in cases) {
            val m = MockDisplayConnection()
            val d = St7789Full(m, size.first, size.second)
            for (r in 0..3) {
                d.setRotation(r)
                val ev = drawn(m) { d.drawPixel(0, 0, 0) }
                val col = ev[0].substring(11, 15).toInt(16)
                val row = ev[1].substring(11, 15).toInt(16)
                assertEquals(want[r], listOf(d.width(), d.height(), col, row))
            }
        }
        val m = MockDisplayConnection()
        rejects { St7789Minimal(m, 241, 320) }
        rejects { St7789Minimal(m, 240, 321) }
        rejects { St7789Minimal(m, 0, 10) }
        rejects { St7789Minimal(m, 240, 320, xOffset = 1) }
        rejects { St7789Minimal(m, rotation = 4) }
    }

    @Test
    fun drawing() {
        val m = MockDisplayConnection()
        val d = St7789Full(m, 135, 240)
        assertEquals(
            listOf("command:2a:00350037", "command:2b:002a002b", "beginWrite:2c", "data:123412341234123412341234", "endWrite"),
            drawn(m) { d.fillRect(1, 2, 3, 2, 0x1234) },
        )
        assertEquals(emptyList<String>(), drawn(m) {
            d.fillRect(135, 0, 5, 5, 0)
            d.fillRect(0, 0, 0, 5, 0)
            d.drawPixel(-1, 0, 1)
        })
        val bitmap = ByteArray(24) { it.toByte() }
        assertEquals("data:000102030405060708090a0b0c0d0e0f1011121314151617", drawn(m) { d.blit(10, 20, 4, 3, bitmap) }[3])
        assertEquals(
            listOf("command:2a:00b900ba", "command:2b:00280029", "beginWrite:2c", "data:08090a0b", "data:10111213", "endWrite"),
            drawn(m) { d.blit(133, -1, 4, 3, bitmap) },
        )
        assertEquals("data:0102030405060708", drawn(m) { d.blit(0, 0, 2, 2, shortArrayOf(0x0102, 0x0304, 0x0506, 0x0708)) }[3])
        rejects { d.blit(0, 0, 4, 3, ByteArray(22)) }

        assertEquals(5, drawn(m) { d.drawLine(9, 5, 0, 5, 1) }.size)
        val diagonal = drawn(m) { d.drawLine(0, 0, 3, 3, 1) }
        assertEquals(20, diagonal.size)
        assertEquals(8, dataBytes(diagonal))
        assertEquals(20, dataBytes(drawn(m) { d.drawRect(0, 0, 4, 3, 1) }))
        assertEquals(24, dataBytes(drawn(m) { d.drawRect(0, 0, 4, 3, 1, true) }))
        assertEquals(
            listOf("command:2a:00350036", "command:2b:0029002a", "beginWrite:2c", "data:00010002", "data:00030004", "endWrite"),
            drawn(m) {
                d.beginPixels(1, 1, 2, 2)
                d.writePixels(byteArrayOf(0, 1, 0, 2))
                d.writePixels(shortArrayOf(3, 4))
                d.endPixels()
            },
        )
        rejects { d.beginPixels(0, 0, 136, 1) }
        rejects { d.beginPixels(-1, 0, 2, 2) }
    }

    @Test
    fun fullOperations() {
        val m = MockDisplayConnection(WireMode.HALF_DUPLEX_PIN)
        val d = St7789Full(m, 240, 280)
        assertEquals(
            listOf("command:33:001e00f00032", "command:37:0023", "command:37:010d", "command:13:", "command:37:0000",
                "command:30:00140077", "command:12:", "command:13:"),
            drawn(m) {
                d.setScrollArea(10, 30)
                d.scroll(5)
                d.scroll(-1)
                d.scrollOff()
                d.setPartialArea(0, 99)
                d.partialOff()
            },
        )
        rejects { d.setScrollArea(200, 80) }
        rejects { d.setPartialArea(0, 280) }
        assertEquals(
            listOf("command:36:08", "command:36:a8", "command:20:", "command:39:", "command:35:01", "command:34:",
                "command:26:08", "command:ab:0102"),
            drawn(m) {
                d.setColorOrder(true)
                d.setRotation(3)
                d.setInversion(false)
                d.setIdle(true)
                d.setTearing(true, true)
                d.setTearing(false)
                d.setGammaCurve(4)
                d.sendCommand(0xAB, 1, 2)
            },
        )
        rejects { d.scroll(1) }
        rejects { d.setRotation(4) }
        rejects { d.setGammaCurve(5) }
        assertEquals(
            listOf("backlight:false", "command:28:", "command:10:", "delay:5", "command:11:", "delay:120", "command:29:", "backlight:true"),
            drawn(m) {
                d.sleep()
                d.wake()
            },
        )
        m.queueRead(0x85.toByte(), 0x85.toByte(), 0x52)
        assertArrayEquals(intArrayOf(0x85, 0x85, 0x52), d.readId())
        val simplex = St7789Full(MockDisplayConnection())
        assertThrows(UnsupportedOperationException::class.java) { simplex.readId() }
    }

    @Test
    fun vendorSettings() {
        val m = MockDisplayConnection()
        val d = St7789Full(m)
        val table = ByteArray(14) { it.toByte() }
        assertEquals(
            listOf("command:51:c8", "command:53:24", "command:55:b3", "command:55:02", "command:c6:ff",
                "command:b2:0c0d003333", "command:b7:35", "command:bb:20", "command:c2:01ff", "command:c3:0b",
                "command:c2:01ff", "command:c4:20", "command:d0:a4a1", "command:e0:000102030405060708090a0b0c0d",
                "command:e1:000102030405060708090a0b0c0d"),
            drawn(m) {
                d.setBrightness(200)
                d.setContentAdaptive(3, 3)
                d.setContentAdaptive(2)
                d.setFrameRate(31, true)
                d.setPorch(12, 13)
                d.setGateVoltage(3, 5)
                d.setVcom(32)
                d.setVrh(11)
                d.setVdv(32)
                d.setPowerControl(2, 2, 1)
                d.setGammaTable(table, table)
            },
        )
        rejects { d.setBrightness(256) }
        rejects { d.setContentAdaptive(4) }
        rejects { d.setContentAdaptive(1, 2) }
        rejects { d.setFrameRate(32) }
        rejects { d.setPorch(0, 1) }
        rejects { d.setGateVoltage(8, 0) }
        rejects { d.setVcom(64) }
        rejects { d.setVrh(40) }
        rejects { d.setVdv(64) }
        rejects { d.setPowerControl(3, 0, 0) }
        rejects { d.setGammaTable(ByteArray(13), table) }
    }
}
