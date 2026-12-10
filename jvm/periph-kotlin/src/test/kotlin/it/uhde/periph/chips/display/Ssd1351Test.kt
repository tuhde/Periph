package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockDisplayConnection
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class Ssd1351Test {

    /** Commands as "CC:params-hex" (Write RAM payloads as "5c:n=len"); delays as "d<ms>". */
    private fun cmds(m: MockDisplayConnection, from: Int): List<String> = m.events().drop(from).mapNotNull {
        when {
            it.startsWith("command:5c:") -> "5c:n=${(it.length - 11) / 2}"
            it.startsWith("command:") -> it.substring(8)
            it.startsWith("delay:") -> "d" + it.substring(6)
            else -> null
        }
    }

    private fun ram(m: MockDisplayConnection, from: Int): Int = m.events().drop(from).sumOf {
        when {
            it.startsWith("data:") -> (it.length - 5) / 2
            it.startsWith("command:5c:") -> (it.length - 11) / 2
            else -> 0
        }
    }

    @Test
    fun initSequence() {
        val m = MockDisplayConnection()
        val d = Ssd1351Minimal(m)
        assertEquals("reset", m.events()[0])
        val c = cmds(m, 1)
        assertEquals(
            listOf("d100", "fd:12", "fd:b1", "ae:", "ca:7f", "a1:00", "a2:00", "a0:44", "b9:", "c1:8a518a", "c7:0f", "a6:", "15:007f", "75:007f"),
            c.subList(0, 14),
        )
        assertEquals(32768, ram(m, 0))
        assertEquals(listOf("af:", "d200"), c.takeLast(2))
        assertEquals(128, d.width())
        assertEquals(128, d.height())
        val m96 = MockDisplayConnection()
        Ssd1351Minimal(m96, 128, 96, 0x74)
        assertTrue(cmds(m96, 0).contains("ca:5f"))
        assertTrue(cmds(m96, 0).contains("a0:74"))
        for ((w, h) in listOf(0 to 128, 129 to 128, 128 to 15, 128 to 129)) {
            assertThrows(IllegalArgumentException::class.java) { Ssd1351Minimal(MockDisplayConnection(), w, h, 0x44) }
        }
    }

    @Test
    fun framebuffer() {
        val d = Ssd1351Full(MockDisplayConnection())
        d.setPixel(0, 0, Ssd1351Minimal.RED)
        d.setPixel(127, 127, Ssd1351Minimal.BLUE)
        d.setPixel(1, 2, 0x1234)
        d.setPixel(-1, 0, 1)
        d.setPixel(128, 0, 1)
        d.setPixel(0, 128, 1)
        assertEquals(Ssd1351Minimal.RED, d.getPixel(0, 0))
        assertEquals(Ssd1351Minimal.BLUE, d.getPixel(127, 127))
        assertEquals(0x1234, d.getPixel(1, 2))
        assertEquals(0, d.getPixel(200, 200))
        assertEquals(0xF800, Ssd1351Minimal.rgb(255, 0, 0))
        d.fill(Ssd1351Minimal.GREEN)
        assertEquals(Ssd1351Minimal.GREEN, d.getPixel(50, 50))
        d.clear(0)
        d.drawLine(0, 0, 4, 4, Ssd1351Minimal.WHITE)
        assertEquals(Ssd1351Minimal.WHITE, d.getPixel(2, 2))
        assertEquals(0, d.getPixel(4, 0))
        d.clear(0)
        d.drawRect(2, 2, 4, 3, Ssd1351Minimal.WHITE, false)
        d.drawRect(10, 10, 3, 3, Ssd1351Minimal.RED, true)
        assertEquals(0, d.getPixel(3, 3))
        assertEquals(Ssd1351Minimal.RED, d.getPixel(11, 11))
        d.blit(20, 20, byteArrayOf(0, 1, 0, 2, 0, 3, 0, 4), 2, 2)
        assertEquals(1, d.getPixel(20, 20))
        assertEquals(4, d.getPixel(21, 21))
    }

    @Test
    fun showAndRegion() {
        val m = MockDisplayConnection()
        val d = Ssd1351Full(m)
        d.clear(Ssd1351Minimal.RED)
        var n = m.events().size
        d.show()
        assertEquals(listOf("15:007f", "75:007f", "5c:n=32768"), cmds(m, n))
        assertTrue(m.events()[n + 2].startsWith("command:5c:f800f800"))
        d.setPixel(10, 20, 0x1234)
        n = m.events().size
        d.showRegion(10, 20, 4, 2)
        assertEquals(listOf("15:0a0d", "75:1415"), cmds(m, n).subList(0, 2))
        assertEquals(16, ram(m, n))
        n = m.events().size
        d.showRegion(120, 120, 20, 20)
        assertEquals(listOf("15:787f", "75:787f"), cmds(m, n).subList(0, 2))
        assertEquals(128, ram(m, n))
        n = m.events().size
        d.showRegion(200, 0, 5, 5)
        assertEquals(n, m.events().size)
    }

    @Test
    fun settingsAndPower() {
        val m = MockDisplayConnection()
        val d = Ssd1351Full(m)
        var n = m.events().size
        d.setContrast(1, 2, 3)
        d.setMasterContrast(16)
        d.setMasterContrast(0)
        for (mode in 0..3) d.setDisplayMode(mode)
        d.setRemap(0x74)
        d.setFlip(false, false)
        d.setFlip(true, true)
        d.setColorOrder(false)
        d.setColorOrder(true)
        d.setStartLine(0xFF)
        d.setDisplayOffset(32)
        d.setMultiplex(96)
        d.setMultiplex(4)
        d.setClock(1, 13)
        d.setPhaseLength(2, 8)
        d.setSecondPrecharge(8)
        d.setPrechargeVoltage(0xFF)
        d.setVcomh(5)
        d.setGrayTable(null)
        d.setVsl(true)
        d.setVsl(false)
        d.setVddRegulator(false)
        d.setGpio(2, 3)
        d.setCommandLock(true)
        d.setCommandLock(false)
        assertEquals(
            listOf(
                "c1:010203", "c7:0f", "c7:00", "a4:", "a5:", "a6:", "a7:",
                "a0:74", "a0:64", "a0:76", "a0:72", "a0:76",
                "a1:7f", "a2:20", "ca:5f", "ca:0f", "b3:d1", "b1:82", "b6:08", "bb:1f", "be:05", "b9:",
                "b4:a2b555", "b4:a0b555", "ab:00", "b5:0e", "fd:16", "fd:12",
            ),
            cmds(m, n),
        )
        val table = IntArray(63) { 2 * it }
        n = m.events().size
        d.setGrayTable(table)
        assertTrue(cmds(m, n)[0].startsWith("b8:0002040608"))
        val bad = table.clone().also { it[5] = it[4] + 1 }
        val big = table.clone().also { it[62] = 200 }
        n = m.events().size
        assertThrows(IllegalArgumentException::class.java) { d.setGrayTable(bad) }
        assertThrows(IllegalArgumentException::class.java) { d.setGrayTable(big) }
        assertThrows(IllegalArgumentException::class.java) { d.setGrayTable(IntArray(62)) }
        assertEquals(n, m.events().size)

        n = m.events().size
        d.scrollHorizontal(true, 1, 0, 128, 1)
        d.scrollHorizontal(false, 2, 8, 16, 3)
        d.scrollStart()
        assertEquals(listOf("96:0100800001", "96:8208100003", "9f:"), cmds(m, n))
        n = m.events().size
        d.scrollStop()
        val c = cmds(m, n)
        assertEquals("9e:", c[0])
        assertEquals("5c:n=32768", c[3])
        n = m.events().size
        d.sleep()
        d.wake()
        assertEquals(listOf("ae:", "af:", "d200"), cmds(m, n))
        n = m.events().size
        d.sleep(true)
        d.wake()
        assertEquals(listOf("ae:", "ab:00", "ab:01", "d1", "af:", "d200"), cmds(m, n))
        n = m.events().size
        d.displayOff()
        d.displayOn()
        d.sendCommand(0xAA, 0x12, 0x34)
        assertEquals(listOf("ae:", "af:", "aa:1234"), cmds(m, n))
    }
}
