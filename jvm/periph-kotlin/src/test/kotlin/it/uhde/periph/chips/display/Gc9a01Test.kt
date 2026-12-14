package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockDisplayConnection
import it.uhde.periph.connection.WireMode
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class Gc9a01Test {

    /** Events recorded while running [action]. */
    private fun drawn(m: MockDisplayConnection, action: () -> Unit): List<String> {
        m.events().clear()
        action()
        return m.events().toList()
    }

    private fun rejects(action: () -> Unit) {
        assertThrows(IllegalArgumentException::class.java) { action() }
    }

    private fun rotations(m: MockDisplayConnection, d: Gc9a01Full) = drawn(m) { (0..3).forEach { d.setRotation(it) } }

    @Test
    fun initSequence() {
        val m = MockDisplayConnection()
        val d = Gc9a01Minimal(m)
        assertEquals(
            listOf("backlight:false", "reset", "delay:120", "command:01:", "delay:150", "command:11:", "delay:120", "command:3a:55", "command:36:48", "command:21:", "command:ef:", "command:eb:14", "command:fe:", "command:ef:", "command:eb:14", "command:84:40", "command:85:ff", "command:86:ff", "command:87:ff", "command:88:0a", "command:89:21", "command:8a:00", "command:8b:80", "command:8c:01", "command:8d:01", "command:8e:ff", "command:8f:ff", "command:b6:0000", "command:90:08080808", "command:bd:06", "command:bc:00", "command:ff:600104", "command:c3:13", "command:c4:13", "command:c9:22", "command:be:11", "command:e1:100e", "command:df:210c02", "command:f0:45090808262a", "command:f1:43707236376f", "command:f2:45090808262a", "command:f3:43707236376f", "command:ed:1b0b", "command:ae:77", "command:cd:63", "command:e8:34", "command:62:180d71ed7070180f71ef7070", "command:63:181171f17070181371f37070", "command:64:2829f101f10007", "command:66:3c00cd67454510000000", "command:67:003c0000000154103298", "command:74:10858000004e00", "command:98:3e07", "command:13:", "command:2a:000000ef", "command:2b:000000ef", "beginWrite:2c"),
            m.events().take(57),
        )
        assertEquals(240 * 240 * 2, m.events().filter { it.startsWith("data:") }.sumOf { (it.length - 5) / 2 })
        assertEquals(listOf("endWrite", "command:29:", "backlight:true"), m.events().takeLast(3))
        assertEquals(240, d.width())
        assertEquals(240, d.height())
        rejects { Gc9a01Minimal(MockDisplayConnection(), rotation = 4) }
    }

    @Test
    fun madctlWithAndWithoutMirror() {
        val m = MockDisplayConnection()
        assertEquals(listOf("command:36:48", "command:36:28", "command:36:88", "command:36:e8"),
            rotations(m, Gc9a01Full(m)))
        val n = MockDisplayConnection()
        assertEquals(listOf("command:36:00", "command:36:60", "command:36:c0", "command:36:a0"),
            rotations(n, Gc9a01Full(n, mirrorX = false, bgr = false)))
        val o = MockDisplayConnection()
        assertEquals(listOf("command:36:40", "command:36:20", "command:36:80", "command:36:e0"),
            rotations(o, Gc9a01Full(o, bgr = false)))
    }

    @Test
    fun drawingAndGenericOperations() {
        val m = MockDisplayConnection(WireMode.HALF_DUPLEX_PIN)
        val d = Gc9a01Full(m)
        assertEquals(
            listOf("command:2a:00010003", "command:2b:00020003", "beginWrite:2c", "data:123412341234123412341234", "endWrite"),
            drawn(m) { d.fillRect(1, 2, 3, 2, 0x1234) },
        )
        assertEquals(listOf("command:33:000a00c8001e"), drawn(m) { d.setScrollArea(10, 30) })
        assertEquals(
            listOf("backlight:false", "command:28:", "command:10:", "delay:120", "command:11:", "delay:120",
                "command:29:", "backlight:true"),
            drawn(m) { d.sleep(); d.wake() },
        )
        m.queueRead(0x00.toByte(), 0x9A.toByte(), 0x01.toByte())
        assertArrayEquals(intArrayOf(0x00, 0x9A, 0x01), d.readId())
    }

    @Test
    fun vendorSettings() {
        val m = MockDisplayConnection()
        val d = Gc9a01Full(m)
        val positive = ByteArray(12) { it.toByte() }
        val negative = ByteArray(12) { (20 + it).toByte() }
        assertEquals(
            listOf("command:51:c8", "command:53:24", "command:e8:04", "command:e8:14", "command:e8:24", "command:e8:34", "command:e8:44", "command:c3:13", "command:c4:12", "command:c9:22", "command:f2:000102030405", "command:f3:060708090a0b", "command:f0:141516171819", "command:f1:1a1b1c1d1e1f"),
            drawn(m) {
                d.setBrightness(200)
                for (dots in listOf(0, 1, 2, 4, 8)) d.setDotInversion(dots)
                d.setPowerControl(19, 18, 34)
                d.setGammaTable(positive, negative)
            },
        )
        rejects { d.setGammaCurve(1) }
        rejects { d.setBrightness(256) }
        rejects { d.setDotInversion(3) }
        rejects { d.setPowerControl(128, 0, 0) }
        rejects { d.setPowerControl(0, -1, 0) }
        rejects { d.setPowerControl(0, 0, 64) }
        rejects { d.setGammaTable(ByteArray(11), negative) }
    }
}
