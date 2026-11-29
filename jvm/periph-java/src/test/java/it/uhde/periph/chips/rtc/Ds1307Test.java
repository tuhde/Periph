package it.uhde.periph.chips.rtc;

import it.uhde.periph.connection.MockConnection;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Ds1307Test {

    private static int reg(MockConnection c, int reg) {
        Integer v = c.registers().get(reg);
        return v == null ? 0 : v;
    }

    /** Register writes (register byte plus data) from index {@code from} on. */
    private static List<byte[]> dataWrites(MockConnection c, int from) {
        List<byte[]> out = new ArrayList<>();
        for (byte[] w : c.writes().subList(from, c.writes().size())) if (w.length >= 2) out.add(w);
        return out;
    }

    private static byte[] bytes(int... v) {
        byte[] b = new byte[v.length];
        for (int i = 0; i < v.length; i++) b[i] = (byte) v[i];
        return b;
    }

    @Test
    void constructorReadsOnly() throws Exception {
        MockConnection connection = new MockConnection();
        new Ds1307Minimal(connection);
        assertEquals(1, connection.writes().size());
        assertArrayEquals(new byte[]{0x00}, connection.writes().get(0));
    }

    @Test
    void datetimeDecodeAndWrite() throws Exception {
        MockConnection connection = new MockConnection();
        // 2026-11-29 Sunday 14:30:45 with CH set (masked off).
        connection.setRegister(0x00, 0xC5, 0x30, 0x14, 0x07, 0x29, 0x11, 0x26);
        Ds1307Minimal rtc = new Ds1307Minimal(connection);
        assertEquals(new Ds1307Minimal.DateTime(2026, 11, 29, 7, 14, 30, 45), rtc.getDatetime());
        int[][] hours = {{0x62, 14}, {0x52, 0}, {0x72, 12}, {0x51, 11}, {0x23, 23}};
        for (int[] h : hours) {
            connection.setRegister(0x02, h[0]);
            assertEquals(h[1], rtc.getDatetime().hour(), "HOURS 0x" + Integer.toHexString(h[0]));
        }

        int before = connection.writes().size();
        rtc.setDatetime(2026, 11, 29, 7, 23, 59, 58);
        List<byte[]> w = dataWrites(connection, before);
        assertEquals(1, w.size());
        assertArrayEquals(bytes(0x00, 0x58, 0x59, 0x23, 0x07, 0x29, 0x11, 0x26), w.get(0));

        before = connection.writes().size();
        int[][] bad = {
                {2100, 1, 1, 5, 0, 0, 0}, {1999, 1, 1, 5, 0, 0, 0}, {2026, 1, 1, 0, 0, 0, 0},
                {2026, 1, 1, 8, 0, 0, 0}, {2026, 13, 1, 1, 0, 0, 0}, {2026, 1, 32, 1, 0, 0, 0},
                {2026, 1, 1, 1, 24, 0, 0}, {2026, 1, 1, 1, 0, 60, 0}, {2026, 1, 1, 1, 0, 0, 60}};
        for (int[] b : bad) {
            assertThrows(IllegalArgumentException.class, () -> rtc.setDatetime(b[0], b[1], b[2], b[3], b[4], b[5], b[6]));
        }
        assertTrue(dataWrites(connection, before).isEmpty());
    }

    @Test
    void haltStart() throws Exception {
        MockConnection connection = new MockConnection();
        connection.setRegister(0x00, 0x42);
        Ds1307Full rtc = new Ds1307Full(connection);
        assertTrue(rtc.isRunning());
        assertTrue(rtc.valid());
        rtc.halt();
        assertEquals(0xC2, reg(connection, 0x00));
        assertFalse(rtc.isRunning());
        assertFalse(rtc.valid());
        rtc.start();
        assertEquals(0x42, reg(connection, 0x00));
    }

    @Test
    void partialAccess() throws Exception {
        MockConnection connection = new MockConnection();
        connection.setRegister(0x00, 0x05, 0x07, 0x69, 0x03, 0x31, 0x12, 0x99);
        Ds1307Full rtc = new Ds1307Full(connection);
        assertEquals(new Ds1307Full.Time(21, 7, 5), rtc.getTime());
        assertEquals(new Ds1307Full.Date(2099, 12, 31, 3), rtc.getDate());

        // setTime keeps CH and the 12-hour mode.
        connection.setRegister(0x00, 0x80, 0x00, 0x40);
        int before = connection.writes().size();
        rtc.setTime(13, 45, 30);
        List<byte[]> w = dataWrites(connection, before);
        assertEquals(1, w.size());
        assertArrayEquals(bytes(0x00, 0xB0, 0x45, 0x61), w.get(0));
        connection.setRegister(0x00, 0x00, 0x00, 0x00);
        before = connection.writes().size();
        rtc.setTime(0, 0, 9);
        assertArrayEquals(bytes(0x00, 0x09, 0x00, 0x00), dataWrites(connection, before).get(0));

        before = connection.writes().size();
        rtc.setDate(2024, 2, 29, 4);
        assertArrayEquals(bytes(0x03, 0x04, 0x29, 0x02, 0x24), dataWrites(connection, before).get(0));

        before = connection.writes().size();
        assertThrows(IllegalArgumentException.class, () -> rtc.setTime(24, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> rtc.setDate(2026, 0, 1, 1));
        assertTrue(dataWrites(connection, before).isEmpty());
    }

    @Test
    void hourMode() throws Exception {
        MockConnection connection = new MockConnection();
        connection.setRegister(0x02, 0x00);
        Ds1307Full rtc = new Ds1307Full(connection);
        rtc.setHourMode(true);
        assertEquals(0x52, reg(connection, 0x02));
        connection.setRegister(0x02, 0x12);
        rtc.setHourMode(true);
        assertEquals(0x72, reg(connection, 0x02));
        connection.setRegister(0x02, 0x23);
        rtc.setHourMode(true);
        assertEquals(0x71, reg(connection, 0x02));
        rtc.setHourMode(false);
        assertEquals(0x23, reg(connection, 0x02));
    }

    @Test
    void squareWaveAndOutput() throws Exception {
        MockConnection connection = new MockConnection();
        connection.setRegister(0x07, 0x83);
        Ds1307Full rtc = new Ds1307Full(connection);
        int[][] rates = {{1, 0x90}, {4096, 0x91}, {8192, 0x92}, {32768, 0x93}};
        for (int[] r : rates) {
            rtc.setSquareWave(r[0]);
            assertEquals(r[1], reg(connection, 0x07), r[0] + " Hz");
        }
        rtc.setSquareWave(null);
        assertEquals(0x83, reg(connection, 0x07));
        assertThrows(IllegalArgumentException.class, () -> rtc.setSquareWave(512));
        rtc.setSquareWave(1);
        rtc.setOutput(false);
        assertEquals(0x00, reg(connection, 0x07));
        rtc.setOutput(true);
        assertEquals(0x80, reg(connection, 0x07));
        assertEquals(0x80, rtc.getControl());
    }

    @Test
    void ram() throws Exception {
        MockConnection connection = new MockConnection();
        Ds1307Full rtc = new Ds1307Full(connection);
        int before = connection.writes().size();
        rtc.writeRam(0, "Hi".getBytes());
        assertArrayEquals(bytes(0x08, 'H', 'i'), dataWrites(connection, before).get(0));
        assertArrayEquals("Hi".getBytes(), rtc.readRam(0, 2));
        rtc.writeRam(55, bytes(0xA5));
        assertEquals(0xA5, reg(connection, 0x3F));
        assertArrayEquals(bytes(0xA5), rtc.readRam(55, 1));
        before = connection.writes().size();
        assertThrows(IllegalArgumentException.class, () -> rtc.readRam(56, 1));
        assertThrows(IllegalArgumentException.class, () -> rtc.readRam(50, 7));
        assertThrows(IllegalArgumentException.class, () -> rtc.writeRam(55, bytes(1, 2)));
        assertThrows(IllegalArgumentException.class, () -> rtc.readRam(0, 0));
        assertThrows(IllegalArgumentException.class, () -> rtc.writeRam(0, new byte[0]));
        assertEquals(before, connection.writes().size());
    }
}
