package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockDisplayConnection
import it.uhde.periph.connection.WireMode
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class Ili9488Test {

    /** Events recorded while running [action]. */
    private fun drawn(m: MockDisplayConnection, action: () -> Unit): List<String> {
        m.events().clear()
        action()
        return m.events().toList()
    }

    private fun rejects(action: () -> Unit) {
        assertThrows(IllegalArgumentException::class.java) { action() }
    }

    private fun rotations(m: MockDisplayConnection, d: Ili9488Full) = drawn(m) { (0..3).forEach { d.setRotation(it) } }

    @Test
    fun initSequence() {
        val m = MockDisplayConnection()
        val d = Ili9488Minimal(m)
        assertEquals(
            listOf("backlight:false", "reset", "delay:120", "command:01:", "delay:120", "command:11:", "delay:120", "command:3a:66", "command:36:48", "command:20:", "command:e0:00030908160a3f784c090a08161a0f", "command:e1:001619030f05324546040e0d35370f", "command:c0:1715", "command:c1:41", "command:c5:001280", "command:b0:00", "command:b1:a0", "command:b4:02", "command:b6:02023b", "command:b7:c6", "command:f7:a9512c82", "command:13:", "command:2a:0000013f", "command:2b:000001df", "beginWrite:2c"),
            m.events().take(25),
        )
        assertEquals(320 * 480 * 3, m.events().filter { it.startsWith("data:") }.sumOf { (it.length - 5) / 2 })
        assertEquals(listOf("endWrite", "command:29:", "backlight:true"), m.events().takeLast(3))
        assertEquals(320, d.width())
        assertEquals(480, d.height())
        rejects { Ili9488Minimal(MockDisplayConnection(), rotation = 4) }
    }

    @Test
    fun madctlWithAndWithoutMirror() {
        val m = MockDisplayConnection()
        assertEquals(listOf("command:36:48", "command:36:28", "command:36:88", "command:36:e8"),
            rotations(m, Ili9488Full(m)))
        val n = MockDisplayConnection()
        assertEquals(listOf("command:36:00", "command:36:60", "command:36:c0", "command:36:a0"),
            rotations(n, Ili9488Full(n, mirrorX = false, bgr = false)))
        val o = MockDisplayConnection()
        assertEquals(listOf("command:36:40", "command:36:20", "command:36:80", "command:36:e0"),
            rotations(o, Ili9488Full(o, bgr = false)))
    }

    @Test
    fun drawingAndGenericOperations() {
        val m = MockDisplayConnection(WireMode.HALF_DUPLEX_PIN)
        val d = Ili9488Full(m)
        assertEquals(listOf("command:2a:00010002", "command:2b:00020002", "beginWrite:2c", "data:fc0000fc0000", "endWrite"), drawn(m) { d.fillRect(1, 2, 2, 1, 0xF800) })
        assertEquals(listOf("command:33:000a01b8001e"), drawn(m) { d.setScrollArea(10, 30) })
        assertEquals(
            listOf("backlight:false", "command:28:", "command:10:", "delay:120", "command:11:", "delay:120",
                "command:29:", "backlight:true"),
            drawn(m) { d.sleep(); d.wake() },
        )
        m.queueRead(0x01.toByte(), 0x02.toByte(), 0x03.toByte())
        assertArrayEquals(intArrayOf(0x01, 0x02, 0x03), d.readId())
    }

    @Test
    fun pixelsAreCutInSourceUnits() {
        val m = MockDisplayConnection()
        val d = Ili9488Full(m)
        val raw = byteArrayOf(0xF8.toByte(), 0x00, 0x07, 0xE0.toByte(), 0x00, 0x1F, 0x00, 0x1F, 0xF8.toByte(), 0x00, 0x07, 0xE0.toByte())
        val words = shortArrayOf(0xF800.toShort(), 0x07E0, 0x001F, 0x001F, 0xF800.toShort(), 0x07E0)
        val clipped = listOf("command:2a:00000001", "command:2b:00000001", "beginWrite:2c", "data:00fc000000fc", "data:fc000000fc00", "endWrite")
        assertEquals(clipped, drawn(m) { d.blit(-1, 0, 3, 2, raw) })
        assertEquals(clipped, drawn(m) { d.blit(-1, 0, 3, 2, words) })
        d.beginPixels(0, 0, 3, 1)
        val row = listOf("data:fc000000fc000000fc")
        assertEquals(row, drawn(m) { d.writePixels(raw.copyOf(6)) })
        assertEquals(row, drawn(m) { d.writePixels(words.copyOf(3)) })
        d.endPixels()
    }

    @Test
    fun vendorSettings() {
        val m = MockDisplayConnection()
        val d = Ili9488Full(m)
        val table = ByteArray(15) { it.toByte() }
        assertEquals(
            listOf("command:51:c8", "command:53:24", "command:55:02", "command:b1:a011", "command:b1:f31f", "command:b4:02", "command:c0:1f01", "command:c1:47", "command:c5:008080", "command:e0:000102030405060708090a0b0c0d0e", "command:e1:000102030405060708090a0b0c0d0e"),
            drawn(m) {
                d.setBrightness(200)
                d.setContentAdaptive(2)
                d.setFrameRate()
                d.setFrameRate(15, 3, 31)
                d.setDotInversion(2)
                d.setPowerControl(31, 1, 7)
                d.setVcom(128)
                d.setGammaTable(table, table)
            },
        )
        rejects { d.setGammaCurve(1) }
        rejects { d.setBrightness(256) }
        rejects { d.setContentAdaptive(4) }
        rejects { d.setFrameRate(16, 0, 17) }
        rejects { d.setFrameRate(10, 4, 17) }
        rejects { d.setFrameRate(10, 0, 15) }
        rejects { d.setFrameRate(10, 0, 32) }
        rejects { d.setDotInversion(3) }
        rejects { d.setPowerControl(0, 1, 0) }
        rejects { d.setPowerControl(1, 32, 0) }
        rejects { d.setPowerControl(1, 1, 2) }
        rejects { d.setPowerControl(1, 1, 8) }
        rejects { d.setVcom(129) }
        rejects { d.setGammaTable(ByteArray(14), table) }
    }
}
