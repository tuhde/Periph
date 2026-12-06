package it.uhde.periph.chips.memory

import it.uhde.periph.connection.MockConnection
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class Eeram47xxxTest {

    private fun mock(width: Int) = MockConnection().apply { setAddressWidth(width) }

    @Test
    fun sramAccess() {
        val sram = mock(2)
        val ctrl = mock(1)
        val ram = Eeram47xxxFull(sram, 512, ctrl)
        assertTrue(sram.writes().isEmpty() && ctrl.writes().isEmpty())
        assertEquals(512, ram.size())
        assertEquals(2048, Eeram47xxxFull(sram, 2048, ctrl).size())
        assertThrows(IllegalArgumentException::class.java) { Eeram47xxxMinimal(sram, 100) }

        sram.setRegister(0x01FF, 0x42)
        assertEquals(0x42, ram.readByte(0x01FF))
        assertArrayEquals(byteArrayOf(0x01, 0xFF.toByte()), sram.writes().last())
        ram.writeByte(0x0010, 0x99)
        assertEquals(0x99, sram.registers()[0x0010])
        assertArrayEquals(byteArrayOf(0x00, 0x10, 0x99.toByte()), sram.writes().last())
        assertThrows(IllegalArgumentException::class.java) { ram.readByte(512) }
        assertThrows(IllegalArgumentException::class.java) { ram.writeByte(-1, 1) }
        assertEquals(0, Eeram47xxxMinimal(sram, 2048).readByte(0x07FF))

        // Chunking: 70 bytes at maxChunk=30 -> 30 + 30 + 10.
        assertEquals(30, ram.maxChunk)
        val data = ByteArray(70) { it.toByte() }
        sram.writes().clear()
        ram.write(0x0100, data)
        assertEquals(3, sram.writes().size)
        assertEquals(32, sram.writes()[0].size)
        assertEquals(12, sram.writes()[2].size)
        assertEquals(30, sram.writes()[1][1].toInt())
        sram.writes().clear()
        assertArrayEquals(data, ram.read(0x0100, 70))
        assertEquals(3, sram.writes().size)
        assertThrows(IllegalArgumentException::class.java) { ram.maxChunk = 0 }

        ram.fill(0x0000, 65, 0xAB)
        for (i in 0 until 65) assertEquals(0xAB, sram.registers()[i])
        assertNull(sram.registers()[65])
        ram.fill(0x0000, 4)
        for (i in 0 until 4) assertEquals(0, sram.registers()[i])

        ram.write(0x01FE, byteArrayOf(1, 2))
        assertArrayEquals(byteArrayOf(1, 2), ram.read(0x01FE, 2))
        assertThrows(IllegalArgumentException::class.java) { ram.write(0x01FF, byteArrayOf(1, 2)) }
        assertThrows(IllegalArgumentException::class.java) { ram.read(0x01F0, 0x20) }
        assertThrows(IllegalArgumentException::class.java) { ram.fill(0x01FF, 2) }
        assertEquals(0, ram.read(0, 0).size)
    }

    @Test
    fun statusRegister() {
        val ctrl = mock(1)
        val ram = Eeram47xxxFull(mock(2), 512, ctrl)
        ctrl.setRegister(0x00, 0x80 or (5 shl 2) or 0x02 or 0x01)
        assertEquals(0x97, ram.readStatus())
        assertTrue(ram.arrayModified())
        assertTrue(ram.autoStoreEnabled())
        assertTrue(ram.event())
        assertEquals(5, ram.blockProtect())

        ctrl.setRegister(0x00, 0x00)
        assertFalse(ram.arrayModified())
        ram.setAutoStore(true)
        assertArrayEquals(byteArrayOf(0x00, 0x02), ctrl.writes().last())
        ram.setBlockProtect(3)
        assertArrayEquals(byteArrayOf(0x00, (0x02 or (3 shl 2)).toByte()), ctrl.writes().last())
        ram.setAutoStore(false)
        assertArrayEquals(byteArrayOf(0x00, (3 shl 2).toByte()), ctrl.writes().last())
        ctrl.setRegister(0x00, 0x80 or (3 shl 2) or 0x02 or 0x01)
        ram.clearEvent()
        assertArrayEquals(byteArrayOf(0x00, ((3 shl 2) or 0x02).toByte()), ctrl.writes().last())
        assertThrows(IllegalArgumentException::class.java) { ram.setBlockProtect(8) }
        ram.setBlockProtect(0)
        assertArrayEquals(byteArrayOf(0x00, 0x02), ctrl.writes().last())
    }

    @Test
    fun storeRecall() {
        val ctrl = mock(1)
        val ram = Eeram47xxxFull(mock(2), 2048, ctrl)
        ram.store()
        assertEquals(1, ctrl.writes().size)
        assertArrayEquals(byteArrayOf(0x55, 0x33), ctrl.writes().last())
        ram.recall()
        assertArrayEquals(byteArrayOf(0x55, 0xDD.toByte()), ctrl.writes().last())
    }

    @Test
    fun minimal() {
        val ram = Eeram47xxxMinimal(mock(2))
        ram.writeByte(0x0005, 0x77)
        assertEquals(0x77, ram.readByte(0x0005))
    }
}
