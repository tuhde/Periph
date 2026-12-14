package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockDisplayConnection
import it.uhde.periph.connection.WireMode
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class St7796sTest {

    /** Events recorded while running [action]. */
    private fun drawn(m: MockDisplayConnection, action: () -> Unit): List<String> {
        m.events().clear()
        action()
        return m.events().toList()
    }

    private fun rejects(action: () -> Unit) {
        assertThrows(IllegalArgumentException::class.java) { action() }
    }

    private fun rotations(m: MockDisplayConnection, d: St7796sFull) = drawn(m) { (0..3).forEach { d.setRotation(it) } }

    @Test
    fun initSequence() {
        val m = MockDisplayConnection()
        val d = St7796sMinimal(m)
        assertEquals(
            listOf("backlight:false", "reset", "delay:120", "command:01:", "delay:120", "command:11:", "delay:120", "command:3a:55", "command:36:48", "command:20:", "command:f0:c3", "command:f0:96", "command:b4:01", "command:b6:80023b", "command:e8:408a00002919a533", "command:c1:06", "command:c2:a7", "command:c5:18", "command:e0:f0090b0604152f54423c1714181b", "command:e1:e0090b0604032b43423b1614171b", "command:f0:3c", "command:f0:69", "command:13:", "command:2a:0000013f", "command:2b:000001df", "beginWrite:2c"),
            m.events().take(26),
        )
        assertEquals(320 * 480 * 2, m.events().filter { it.startsWith("data:") }.sumOf { (it.length - 5) / 2 })
        assertEquals(listOf("endWrite", "command:29:", "backlight:true"), m.events().takeLast(3))
        assertEquals(320, d.width())
        assertEquals(480, d.height())
        rejects { St7796sMinimal(MockDisplayConnection(), rotation = 4) }
    }

    @Test
    fun madctlWithAndWithoutMirror() {
        val m = MockDisplayConnection()
        assertEquals(listOf("command:36:48", "command:36:28", "command:36:88", "command:36:e8"),
            rotations(m, St7796sFull(m)))
        val n = MockDisplayConnection()
        assertEquals(listOf("command:36:00", "command:36:60", "command:36:c0", "command:36:a0"),
            rotations(n, St7796sFull(n, mirrorX = false, bgr = false)))
        val o = MockDisplayConnection()
        assertEquals(listOf("command:36:40", "command:36:20", "command:36:80", "command:36:e0"),
            rotations(o, St7796sFull(o, bgr = false)))
    }

    @Test
    fun drawingAndGenericOperations() {
        val m = MockDisplayConnection(WireMode.HALF_DUPLEX_PIN)
        val d = St7796sFull(m)
        assertEquals(
            listOf("command:2a:00010003", "command:2b:00020003", "beginWrite:2c", "data:123412341234123412341234", "endWrite"),
            drawn(m) { d.fillRect(1, 2, 3, 2, 0x1234) },
        )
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
    fun vendorSettings() {
        val m = MockDisplayConnection()
        val d = St7796sFull(m)
        val table = ByteArray(14) { it.toByte() }
        assertEquals(
            listOf("command:51:c8", "command:53:24", "command:55:02", "command:f0:c3", "command:f0:96", "command:b1:a010", "command:f0:3c", "command:f0:69", "command:f0:c3", "command:f0:96", "command:b1:f31f", "command:f0:3c", "command:f0:69", "command:f0:c3", "command:f0:96", "command:b4:02", "command:f0:3c", "command:f0:69", "command:f0:c3", "command:f0:96", "command:c1:27", "command:f0:3c", "command:f0:69", "command:f0:c3", "command:f0:96", "command:c0:8025", "command:f0:3c", "command:f0:69", "command:f0:c3", "command:f0:96", "command:c5:3f", "command:f0:3c", "command:f0:69", "command:f0:c3", "command:f0:96", "command:c6:a0", "command:f0:3c", "command:f0:69", "command:f0:c3", "command:f0:96", "command:c6:9f", "command:f0:3c", "command:f0:69", "command:f0:c3", "command:f0:96", "command:e0:000102030405060708090a0b0c0d", "command:e1:000102030405060708090a0b0c0d", "command:f0:3c", "command:f0:69"),
            drawn(m) {
                d.setBrightness(200)
                d.setContentAdaptive(2)
                d.setFrameRate()
                d.setFrameRate(15, 31, 3)
                d.setDotInversion(2)
                d.setPowerControl(39)
                d.setGateVoltages(2, 5)
                d.setVcom(63)
                d.setVcomOffset(-32)
                d.setVcomOffset(31)
                d.setGammaTable(table, table)
            },
        )
        rejects { d.setGammaCurve(1) }
        rejects { d.setBrightness(256) }
        rejects { d.setContentAdaptive(4) }
        rejects { d.setFrameRate(16, 0, 0) }
        rejects { d.setFrameRate(10, 32, 0) }
        rejects { d.setFrameRate(10, 16, 4) }
        rejects { d.setDotInversion(3) }
        rejects { d.setPowerControl(40) }
        rejects { d.setGateVoltages(8, 0) }
        rejects { d.setGateVoltages(0, 8) }
        rejects { d.setVcom(64) }
        rejects { d.setVcomOffset(32) }
        rejects { d.setVcomOffset(-33) }
        rejects { d.setGammaTable(ByteArray(13), table) }
    }
}
