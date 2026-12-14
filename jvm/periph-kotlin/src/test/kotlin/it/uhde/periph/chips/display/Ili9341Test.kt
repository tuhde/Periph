package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockDisplayConnection
import it.uhde.periph.connection.WireMode
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class Ili9341Test {

    /** Events recorded while running [action]. */
    private fun drawn(m: MockDisplayConnection, action: () -> Unit): List<String> {
        m.events().clear()
        action()
        return m.events().toList()
    }

    private fun rejects(action: () -> Unit) {
        assertThrows(IllegalArgumentException::class.java) { action() }
    }

    private fun rotations(m: MockDisplayConnection, d: Ili9341Full) = drawn(m) { (0..3).forEach { d.setRotation(it) } }

    @Test
    fun initSequence() {
        val m = MockDisplayConnection()
        val d = Ili9341Minimal(m)
        assertEquals(
            listOf("backlight:false", "reset", "delay:120", "command:01:", "delay:120", "command:11:", "delay:120", "command:3a:55", "command:36:48", "command:20:", "command:cf:00c130", "command:ed:64031281", "command:e8:850078", "command:cb:392c003402", "command:f7:20", "command:ea:0000", "command:c0:23", "command:c1:10", "command:c5:3e28", "command:c7:86", "command:b1:0018", "command:b6:088227", "command:f2:00", "command:26:01", "command:e0:0f312b0c0e084ef1370710030e0900", "command:e1:000e1403110731c148080f0c31360f", "command:13:", "command:2a:000000ef", "command:2b:0000013f", "beginWrite:2c"),
            m.events().take(30),
        )
        assertEquals(240 * 320 * 2, m.events().filter { it.startsWith("data:") }.sumOf { (it.length - 5) / 2 })
        assertEquals(listOf("endWrite", "command:29:", "backlight:true"), m.events().takeLast(3))
        assertEquals(240, d.width())
        assertEquals(320, d.height())
        rejects { Ili9341Minimal(MockDisplayConnection(), rotation = 4) }
    }

    @Test
    fun madctlWithAndWithoutMirror() {
        val m = MockDisplayConnection()
        assertEquals(listOf("command:36:48", "command:36:28", "command:36:88", "command:36:e8"),
            rotations(m, Ili9341Full(m)))
        val n = MockDisplayConnection()
        assertEquals(listOf("command:36:00", "command:36:60", "command:36:c0", "command:36:a0"),
            rotations(n, Ili9341Full(n, mirrorX = false, bgr = false)))
        val o = MockDisplayConnection()
        assertEquals(listOf("command:36:40", "command:36:20", "command:36:80", "command:36:e0"),
            rotations(o, Ili9341Full(o, bgr = false)))
    }

    @Test
    fun drawingAndGenericOperations() {
        val m = MockDisplayConnection(WireMode.HALF_DUPLEX_PIN)
        val d = Ili9341Full(m)
        assertEquals(
            listOf("command:2a:00010003", "command:2b:00020003", "beginWrite:2c", "data:123412341234123412341234", "endWrite"),
            drawn(m) { d.fillRect(1, 2, 3, 2, 0x1234) },
        )
        assertEquals(listOf("command:33:000a0118001e"), drawn(m) { d.setScrollArea(10, 30) })
        assertEquals(
            listOf("backlight:false", "command:28:", "command:10:", "delay:120", "command:11:", "delay:120",
                "command:29:", "backlight:true"),
            drawn(m) { d.sleep(); d.wake() },
        )
        m.queueRead(0x00.toByte(), 0x93.toByte(), 0x41.toByte())
        assertArrayEquals(intArrayOf(0x00, 0x93, 0x41), d.readId())
    }

    @Test
    fun vendorSettings() {
        val m = MockDisplayConnection()
        val d = Ili9341Full(m)
        val table = ByteArray(15) { it.toByte() }
        assertEquals(
            listOf("command:51:c8", "command:53:24", "command:55:02", "command:b1:0018", "command:b1:031f", "command:b4:04", "command:b4:03", "command:c0:23", "command:c1:12", "command:c5:3e28", "command:c7:86", "command:c7:ff", "command:e0:000102030405060708090a0b0c0d0e", "command:e1:000102030405060708090a0b0c0d0e"),
            drawn(m) {
                d.setBrightness(200)
                d.setContentAdaptive(2)
                d.setFrameRate(24)
                d.setFrameRate(31, 3)
                d.setInversionControl(true, false, false)
                d.setInversionControl(false, true, true)
                d.setPowerControl(35, 2)
                d.setVcom(62, 40)
                d.setVcomOffset(-58)
                d.setVcomOffset(63)
                d.setGammaTable(table, table)
            },
        )
        rejects { d.setBrightness(256) }
        rejects { d.setContentAdaptive(4) }
        rejects { d.setFrameRate(15) }
        rejects { d.setFrameRate(32) }
        rejects { d.setFrameRate(24, 4) }
        rejects { d.setPowerControl(2, 0) }
        rejects { d.setPowerControl(35, 4) }
        rejects { d.setVcom(128, 0) }
        rejects { d.setVcom(0, 101) }
        rejects { d.setVcomOffset(64) }
        rejects { d.setVcomOffset(-64) }
        rejects { d.setGammaTable(ByteArray(14), table) }
    }
}
