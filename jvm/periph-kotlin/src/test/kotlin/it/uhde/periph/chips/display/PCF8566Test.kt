package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockConnection
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class PCF8566Test {

    private fun b(vararg v: Int): ByteArray = ByteArray(v.size) { v[it].toByte() }
    private fun zeros(first: Int, n: Int): ByteArray = ByteArray(1 + n).also { it[0] = first.toByte() }
    private fun init(): ByteArray = ByteArray(14).also { it[0] = 0xC8.toByte() }
    private fun last(c: MockConnection): ByteArray = c.writes().let { it[it.size - 1] }

    @Test
    fun minimal() {
        val c = MockConnection()
        val lcd = PCF8566Minimal(c)
        assertEquals(1, c.writes().size)
        assertArrayEquals(init(), c.writes()[0])

        lcd.clear()
        assertArrayEquals(zeros(0x00, 12), last(c))
        lcd.writeRaw(5, b(0xAB, 0xCD))
        assertArrayEquals(b(0x05, 0xAB, 0xCD), last(c))
        lcd.writeRaw(23, b(0x01))
        assertArrayEquals(b(0x17, 0x01), last(c))
        val n = c.writes().size
        lcd.writeRaw(3, ByteArray(0))
        assertEquals(n, c.writes().size)
        assertThrows(IllegalArgumentException::class.java) { lcd.writeRaw(24, b(1)) }
        assertThrows(IllegalArgumentException::class.java) { lcd.writeRaw(-1, b(1)) }

        lcd.setDigit7seg(3, PCF8566Minimal.SEVEN_SEG[7])
        assertArrayEquals(b(0x06, 0xE0), last(c))
        lcd.setDigit7seg(11, PCF8566Minimal.SEVEN_SEG[8] or PCF8566Minimal.SEG_DP)
        assertArrayEquals(b(0x16, 0xFF), last(c))
        assertThrows(IllegalArgumentException::class.java) { lcd.setDigit7seg(12, 0) }
    }

    @Test
    fun fullModes() {
        val c = MockConnection()
        val lcd = PCF8566Full(c)
        assertArrayEquals(init(), c.writes()[0])
        assertEquals(2, lcd.columnsPerByte())

        lcd.disable()
        assertArrayEquals(b(0x40), last(c))
        lcd.enable()
        assertArrayEquals(b(0x48), last(c))

        for ((bp, bias, mode, cpb, clear) in listOf(
            listOf(1, PCF8566Full.BIAS_1_2, 0x4D, 8, 3),
            listOf(2, PCF8566Full.BIAS_1_3, 0x4A, 4, 6),
            listOf(3, PCF8566Full.BIAS_1_3, 0x4B, 3, 8),
            listOf(4, PCF8566Full.BIAS_1_3, 0x48, 2, 12),
        )) {
            lcd.setMode(bp, bias)
            assertArrayEquals(b(mode), last(c))
            assertEquals(cpb, lcd.columnsPerByte())
            lcd.clear()
            assertArrayEquals(zeros(0x00, clear), last(c))
        }
        assertThrows(IllegalArgumentException::class.java) { lcd.setMode(5) }
        assertThrows(IllegalArgumentException::class.java) { lcd.setMode(4, 2) }
    }

    @Test
    fun fullPowerBlinkBankDevice() {
        val c = MockConnection()
        val lcd = PCF8566Full(c)

        lcd.setPowerSaving(true)
        assertArrayEquals(b(0x58), last(c))
        lcd.setMode(2, PCF8566Full.BIAS_1_2)
        assertArrayEquals(b(0x5E), last(c))
        lcd.disable()
        assertArrayEquals(b(0x56), last(c))
        lcd.enable()
        lcd.setPowerSaving(false)
        assertArrayEquals(b(0x4E), last(c))

        lcd.setBlink(PCF8566Full.BLINK_1_HZ)
        assertArrayEquals(b(0x72), last(c))
        lcd.setBlink(PCF8566Full.BLINK_0_5_HZ, true)
        assertArrayEquals(b(0x77), last(c))
        assertThrows(IllegalArgumentException::class.java) { lcd.setBlink(4) }

        lcd.setBank(1, 0)
        assertArrayEquals(b(0x7A), last(c))
        lcd.setBank(0, 1)
        assertArrayEquals(b(0x79), last(c))
        assertThrows(IllegalArgumentException::class.java) { lcd.setBank(2, 0) }

        lcd.deviceSelect(5)
        assertArrayEquals(b(0x65), last(c))
        assertThrows(IllegalArgumentException::class.java) { lcd.deviceSelect(8) }
    }
}
