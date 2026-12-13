package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockDisplayConnection
import it.uhde.periph.connection.WireMode
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class St7735Test {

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
        val d = St7735Minimal(m)
        assertEquals(
            listOf("backlight:false", "reset", "delay:120", "command:01:", "delay:120", "command:11:", "delay:120", "command:3a:55", "command:36:08", "command:20:", "command:b1:012c2d", "command:b2:012c2d", "command:b3:012c2d012c2d", "command:b4:07", "command:c0:a20284", "command:c1:c5", "command:c2:0a00", "command:c3:8a2a", "command:c4:8aee", "command:c5:0e", "command:e0:021c07123732292d29252b3900010310", "command:e1:031d07062e2c292d2e2e373f00000210", "command:13:", "command:2a:00020081", "command:2b:000100a0", "beginWrite:2c"),
            m.events().take(26),
        )
        assertEquals(128 * 160 * 2, dataBytes(m.events()))
        assertEquals(listOf("endWrite", "command:29:", "backlight:true"), m.events().takeLast(3))
        assertEquals(128, d.width())
        assertEquals(160, d.height())
    }

    private fun offsets(d: St7735Full, m: MockDisplayConnection, rotation: Int): List<Int> {
        d.setRotation(rotation)
        val ev = drawn(m) { d.drawPixel(0, 0, 0) }
        return listOf(d.width(), d.height(), ev[0].substring(11, 15).toInt(16), ev[1].substring(11, 15).toInt(16))
    }

    @Test
    fun geometry() {
        val cases = mapOf(
            St7735Minimal.Panel.GREEN_128X160 to listOf(listOf(128, 160, 2, 1), listOf(160, 128, 1, 2), listOf(128, 160, 2, 1), listOf(160, 128, 1, 2)),
            St7735Minimal.Panel.GREEN_128X128 to listOf(listOf(128, 128, 2, 1), listOf(128, 128, 1, 2), listOf(128, 128, 2, 3), listOf(128, 128, 3, 2)),
            St7735Minimal.Panel.MINI_80X160_IPS to listOf(listOf(80, 160, 26, 1), listOf(160, 80, 1, 26), listOf(80, 160, 26, 1), listOf(160, 80, 1, 26)),
        )
        for ((panel, want) in cases) {
            val m = MockDisplayConnection()
            val d = St7735Full(m, panel)
            for (r in 0..3) assertEquals(want[r], offsets(d, m, r))
        }
        val m = MockDisplayConnection()
        assertEquals(listOf(100, 100, 16, 31), offsets(St7735Full(m, width = 100, height = 100), m, 0))
        assertEquals(listOf(128, 160, 4, 2), offsets(St7735Full(m, xOffset = 0, yOffset = 0), m, 2))
        val presets = listOf(
            Triple(St7735Minimal.Panel.MINI_80X160_IPS, "command:36:08", "command:21:"),
            Triple(St7735Minimal.Panel.BLACK_128X160, "command:36:00", "command:20:"),
        )
        for ((panel, madctl, inversion) in presets) {
            assertEquals(listOf(madctl, inversion), drawn(m) { St7735Minimal(m, panel) }.subList(8, 10))
        }
        assertEquals(listOf("command:36:00", "command:21:"), drawn(m) { St7735Minimal(m, invert = true, bgr = false) }.subList(8, 10))
        rejects { St7735Minimal(m, width = 133) }
        rejects { St7735Minimal(m, height = 163) }
        rejects { St7735Minimal(m, width = -1) }
        rejects { St7735Minimal(m, xOffset = 5) }
        rejects { St7735Minimal(m, rotation = 4) }
    }

    @Test
    fun drawing() {
        val m = MockDisplayConnection()
        val d = St7735Full(m, St7735Minimal.Panel.MINI_80X160_IPS)
        assertEquals(
            listOf("command:2a:001b001d", "command:2b:00030004", "beginWrite:2c", "data:123412341234123412341234", "endWrite"),
            drawn(m) { d.fillRect(1, 2, 3, 2, 0x1234) },
        )
        assertEquals(emptyList<String>(), drawn(m) {
            d.fillRect(80, 0, 5, 5, 0)
            d.fillRect(0, 0, 0, 5, 0)
            d.drawPixel(-1, 0, 1)
        })
        val bitmap = ByteArray(24) { it.toByte() }
        assertEquals("data:000102030405060708090a0b0c0d0e0f1011121314151617", drawn(m) { d.blit(10, 20, 4, 3, bitmap) }[3])
        assertEquals(
            listOf("command:2a:00680069", "command:2b:00010002", "beginWrite:2c", "data:08090a0b", "data:10111213", "endWrite"),
            drawn(m) { d.blit(78, -1, 4, 3, bitmap) },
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
            listOf("command:2a:001b001c", "command:2b:00020003", "beginWrite:2c", "data:00010002", "data:00030004", "endWrite"),
            drawn(m) {
                d.beginPixels(1, 1, 2, 2)
                d.writePixels(byteArrayOf(0, 1, 0, 2))
                d.writePixels(shortArrayOf(3, 4))
                d.endPixels()
            },
        )
        rejects { d.beginPixels(0, 0, 81, 1) }
        rejects { d.beginPixels(-1, 0, 2, 2) }
    }

    @Test
    fun fullOperations() {
        val m = MockDisplayConnection(WireMode.HALF_DUPLEX_PIN)
        val d = St7735Full(m)
        assertEquals(
            listOf("command:33:000b0078001f", "command:37:0010", "command:37:0082", "command:13:", "command:37:0000",
                "command:30:00010064", "command:12:", "command:13:"),
            drawn(m) {
                d.setScrollArea(10, 30)
                d.scroll(5)
                d.scroll(-1)
                d.scrollOff()
                d.setPartialArea(0, 99)
                d.partialOff()
            },
        )
        rejects { d.setScrollArea(100, 60) }
        rejects { d.setPartialArea(0, 160) }
        assertEquals(
            listOf("command:36:00", "command:36:a0", "command:21:", "command:39:", "command:35:01", "command:34:",
                "command:26:08", "command:ab:0102"),
            drawn(m) {
                d.setColorOrder(false)
                d.setRotation(3)
                d.setInversion(true)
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
            listOf("backlight:false", "command:28:", "command:10:", "delay:120", "command:11:", "delay:120", "command:29:", "backlight:true"),
            drawn(m) {
                d.sleep()
                d.wake()
            },
        )
        m.queueRead(0x7C, 0x89.toByte(), 0xF0.toByte())
        assertArrayEquals(intArrayOf(0x7C, 0x89, 0xF0), d.readId())
        val simplex = St7735Full(MockDisplayConnection())
        assertThrows(UnsupportedOperationException::class.java) { simplex.readId() }
    }

    @Test
    fun vendorSettings() {
        val m = MockDisplayConnection()
        val d = St7735Full(m)
        val table = ByteArray(16) { it.toByte() }
        assertEquals(
            listOf("command:b1:012c2d", "command:b4:07", "command:b4:02", "command:c0:a20284", "command:c1:c5", "command:c5:0e", "command:e0:000102030405060708090a0b0c0d0e0f", "command:e1:000102030405060708090a0b0c0d0e0f"),
            drawn(m) {
                d.setFrameRate(1)
                d.setInversionControl(true, true, true)
                d.setInversionControl(false, true, false)
                d.setPowerControl(5, 2, 2)
                d.setGateVoltage(3, 1, 1)
                d.setVcom(14)
                d.setGammaTable(table, table)
            },
        )
        rejects { d.setFrameRate(16) }
        rejects { d.setFrameRate(1, 0, 1) }
        rejects { d.setFrameRate(1, 1, 64) }
        rejects { d.setPowerControl(8, 0, 0) }
        rejects { d.setPowerControl(0, 32, 0) }
        rejects { d.setGateVoltage(0, 0, 3) }
        rejects { d.setGateVoltage(0, 4, 0) }
        rejects { d.setVcom(64) }
        rejects { d.setGammaTable(ByteArray(14), table) }
    }
}
