package it.uhde.periph.chips.memory;

import it.uhde.periph.connection.MockConnection;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class Eeram47xxxTest {

    private static MockConnection mock(int width) {
        MockConnection c = new MockConnection();
        c.setAddressWidth(width);
        return c;
    }

    private static byte[] last(MockConnection c) {
        return c.writes().get(c.writes().size() - 1);
    }

    @Test
    void sramAccess() throws Exception {
        MockConnection sram = mock(2);
        MockConnection ctrl = mock(1);
        Eeram47xxxFull ram = new Eeram47xxxFull(sram, 512, ctrl);
        assertTrue(sram.writes().isEmpty() && ctrl.writes().isEmpty());
        assertEquals(512, ram.size());
        assertEquals(2048, new Eeram47xxxFull(sram, 2048, ctrl).size());
        assertThrows(IllegalArgumentException.class, () -> new Eeram47xxxMinimal(sram, 100));

        sram.setRegister(0x01FF, 0x42);
        assertEquals(0x42, ram.readByte(0x01FF));
        assertArrayEquals(new byte[]{0x01, (byte) 0xFF}, last(sram));
        ram.writeByte(0x0010, 0x99);
        assertEquals(0x99, sram.registers().get(0x0010));
        assertArrayEquals(new byte[]{0x00, 0x10, (byte) 0x99}, last(sram));
        assertThrows(IllegalArgumentException.class, () -> ram.readByte(512));
        assertThrows(IllegalArgumentException.class, () -> ram.writeByte(-1, 1));
        assertEquals(0, new Eeram47xxxMinimal(sram, 2048).readByte(0x07FF));

        // Chunking: 70 bytes at maxChunk=30 -> 30 + 30 + 10.
        assertEquals(30, ram.getMaxChunk());
        byte[] data = new byte[70];
        for (int i = 0; i < 70; i++) data[i] = (byte) i;
        sram.writes().clear();
        ram.write(0x0100, data);
        assertEquals(3, sram.writes().size());
        assertEquals(32, sram.writes().get(0).length);
        assertEquals(12, sram.writes().get(2).length);
        assertEquals(30, sram.writes().get(1)[1] & 0xFF);
        sram.writes().clear();
        assertArrayEquals(data, ram.read(0x0100, 70));
        assertEquals(3, sram.writes().size());
        assertThrows(IllegalArgumentException.class, () -> ram.setMaxChunk(0));

        ram.fill(0x0000, 65, 0xAB);
        for (int i = 0; i < 65; i++) assertEquals(0xAB, sram.registers().get(i));
        assertNull(sram.registers().get(65));
        ram.fill(0x0000, 4);
        for (int i = 0; i < 4; i++) assertEquals(0, sram.registers().get(i));

        ram.write(0x01FE, new byte[]{1, 2});
        assertArrayEquals(new byte[]{1, 2}, ram.read(0x01FE, 2));
        assertThrows(IllegalArgumentException.class, () -> ram.write(0x01FF, new byte[]{1, 2}));
        assertThrows(IllegalArgumentException.class, () -> ram.read(0x01F0, 0x20));
        assertThrows(IllegalArgumentException.class, () -> ram.fill(0x01FF, 2));
        assertEquals(0, ram.read(0, 0).length);
    }

    @Test
    void statusRegister() throws Exception {
        MockConnection ctrl = mock(1);
        Eeram47xxxFull ram = new Eeram47xxxFull(mock(2), 512, ctrl);
        ctrl.setRegister(0x00, 0x80 | (5 << 2) | 0x02 | 0x01);
        assertEquals(0x97, ram.readStatus());
        assertTrue(ram.arrayModified());
        assertTrue(ram.autoStoreEnabled());
        assertTrue(ram.event());
        assertEquals(5, ram.blockProtect());

        ctrl.setRegister(0x00, 0x00);
        assertFalse(ram.arrayModified());
        ram.setAutoStore(true);
        assertArrayEquals(new byte[]{0x00, 0x02}, last(ctrl));
        ram.setBlockProtect(3);
        assertArrayEquals(new byte[]{0x00, (byte) (0x02 | (3 << 2))}, last(ctrl));
        ram.setAutoStore(false);
        assertArrayEquals(new byte[]{0x00, (byte) (3 << 2)}, last(ctrl));
        ctrl.setRegister(0x00, 0x80 | (3 << 2) | 0x02 | 0x01);
        ram.clearEvent();
        assertArrayEquals(new byte[]{0x00, (byte) ((3 << 2) | 0x02)}, last(ctrl));
        assertThrows(IllegalArgumentException.class, () -> ram.setBlockProtect(8));
        ram.setBlockProtect(0);
        assertArrayEquals(new byte[]{0x00, 0x02}, last(ctrl));
    }

    @Test
    void storeRecall() throws Exception {
        MockConnection ctrl = mock(1);
        Eeram47xxxFull ram = new Eeram47xxxFull(mock(2), 2048, ctrl);
        ram.store();
        assertEquals(1, ctrl.writes().size());
        assertArrayEquals(new byte[]{0x55, 0x33}, last(ctrl));
        ram.recall();
        assertArrayEquals(new byte[]{0x55, (byte) 0xDD}, last(ctrl));
    }

    @Test
    void minimal() throws Exception {
        Eeram47xxxMinimal ram = new Eeram47xxxMinimal(mock(2));
        ram.writeByte(0x0005, 0x77);
        assertEquals(0x77, ram.readByte(0x0005));
    }
}
