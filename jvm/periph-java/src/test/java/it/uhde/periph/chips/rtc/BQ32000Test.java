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

class BQ32000Test {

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

    @Test
    void constructorReadsOnly() throws Exception {
        MockConnection connection = new MockConnection();
        new BQ32000Minimal(connection);
        assertEquals(1, connection.writes().size());
        assertArrayEquals(new byte[]{0x00}, connection.writes().get(0));
    }

    @Test
    void datetimeDecodeAndWrite() throws Exception {
        MockConnection connection = new MockConnection();
        // 2026-11-28 Saturday 14:30:45 with STOP, OF, CENT_EN, CENT set (masked off).
        connection.setRegister(0x00, 0xC5, 0xB0, 0xD4, 0x07, 0x28, 0x11, 0x26);
        BQ32000Minimal rtc = new BQ32000Minimal(connection);
        assertEquals(new BQ32000Minimal.DateTime(2026, 11, 28, 6, 14, 30, 45), rtc.getDatetime());
        connection.setRegister(0x03, 0x01);
        assertEquals(0, rtc.getDatetime().weekday());

        int before = connection.writes().size();
        rtc.setDatetime(2026, 11, 28, 6, 23, 59, 58);
        List<byte[]> w = dataWrites(connection, before);
        assertEquals(1, w.size());
        assertArrayEquals(new byte[]{0x00, 0x58, 0x59, 0x23, 0x07, 0x28, 0x11, 0x26}, w.get(0));
        rtc.setDatetime(2000, 1, 2, 0, 0, 0, 0);
        assertEquals(0x01, reg(connection, 0x03));

        int n = connection.writes().size();
        assertThrows(IllegalArgumentException.class, () -> rtc.setDatetime(2100, 1, 1, 5, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> rtc.setDatetime(1999, 1, 1, 5, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> rtc.setDatetime(2026, 1, 1, 7, 0, 0, 0));
        assertEquals(n, connection.writes().size());
    }

    @Test
    void oscillatorAndCenturyBits() throws Exception {
        MockConnection connection = new MockConnection();
        connection.setRegister(0x00, 0x42, 0xB7, 0x23);
        BQ32000Full rtc = new BQ32000Full(connection);
        assertTrue(rtc.oscillatorFailed());
        rtc.clearOscillatorFail();
        assertEquals(0x37, reg(connection, 0x01));
        assertFalse(rtc.oscillatorFailed());
        rtc.stopOscillator();
        assertEquals(0xC2, reg(connection, 0x00));
        rtc.startOscillator();
        assertEquals(0x42, reg(connection, 0x00));
        rtc.setCentury(true, 1);
        assertEquals(0xE3, reg(connection, 0x02));
        assertEquals(new BQ32000Full.Century(true, 1), rtc.getCentury());
        rtc.setCentury(false, 0);
        assertEquals(0x23, reg(connection, 0x02));
    }

    @Test
    void calibrationEncoding() throws Exception {
        assertEquals(0x06, BQ32000Full.ppmToCalibration(12.2));
        assertEquals(0x25, BQ32000Full.ppmToCalibration(-20));
        assertEquals(0x1F, BQ32000Full.ppmToCalibration(63));
        assertEquals(0x3F, BQ32000Full.ppmToCalibration(-126));
        assertEquals(0x00, BQ32000Full.ppmToCalibration(-1));
        assertThrows(IllegalArgumentException.class, () -> BQ32000Full.ppmToCalibration(64));
        assertThrows(IllegalArgumentException.class, () -> BQ32000Full.ppmToCalibration(-127));
        assertEquals(61.035, BQ32000Full.calibrationToPpm(0x1E), 0.001);
        assertEquals(-126.139, BQ32000Full.calibrationToPpm(0x3F), 0.001);
        assertEquals(0.0, BQ32000Full.calibrationToPpm(0xC0), 0.0);

        MockConnection connection = new MockConnection();
        connection.setRegister(0x07, 0x80);
        BQ32000Full rtc = new BQ32000Full(connection);
        rtc.setCalibration(-20);
        assertEquals(0xA5, reg(connection, 0x07));
        assertEquals(-20.345, rtc.getCalibration(), 0.001);
        int n = connection.writes().size();
        assertThrows(IllegalArgumentException.class, () -> rtc.setCalibration(100));
        assertEquals(n, connection.writes().size());
    }

    @Test
    void irqAndCalibrationOutput() throws Exception {
        MockConnection connection = new MockConnection();
        connection.setRegister(0x07, 0xC5);
        BQ32000Full rtc = new BQ32000Full(connection);
        rtc.setIrq(false);
        assertEquals(0x05, reg(connection, 0x07));
        rtc.setIrq(true);
        assertEquals(0x85, reg(connection, 0x07));

        int before = connection.writes().size();
        rtc.setCalibrationOutput(1);
        List<byte[]> w = dataWrites(connection, before);
        assertArrayEquals(new byte[]{0x20, 0x5E}, w.get(0));
        assertArrayEquals(new byte[]{0x21, (byte) 0xC7}, w.get(1));
        assertArrayEquals(new byte[]{0x22, 0x01}, w.get(2));
        assertEquals(0xC5, reg(connection, 0x07));

        before = connection.writes().size();
        rtc.setCalibrationOutput(512);
        assertArrayEquals(new byte[]{0x22, 0x00}, dataWrites(connection, before).get(2));
        rtc.setCalibrationOutput(null);
        assertEquals(0x85, reg(connection, 0x07));
        assertThrows(IllegalArgumentException.class, () -> rtc.setCalibrationOutput(32768));
    }

    @Test
    void trickleChargerAndRawAccess() throws Exception {
        MockConnection connection = new MockConnection();
        connection.setRegister(0x08, 0x90, 0xAA);
        BQ32000Full rtc = new BQ32000Full(connection);
        rtc.enableTrickleCharge(false);
        assertEquals(0xA5, reg(connection, 0x09));
        assertEquals(0xB0, reg(connection, 0x08));
        rtc.enableTrickleCharge(true);
        assertEquals(0xE5, reg(connection, 0x09));
        rtc.disableTrickleCharge();
        assertEquals(0x90, reg(connection, 0x08));
        assertEquals(0xAA, reg(connection, 0x09));

        rtc.writeRegister(0x08, 0xFF);
        assertEquals(0xB0, reg(connection, 0x08));
        rtc.writeRegister(0x09, 0x00);
        assertEquals(0xA0, reg(connection, 0x09));
        rtc.writeRegister(0x07, 0x5A);
        assertEquals(0x5A, rtc.readRegister(0x07));
        assertThrows(IllegalArgumentException.class, () -> rtc.readRegister(0x0A));
        assertThrows(IllegalArgumentException.class, () -> rtc.writeRegister(0x22, 1));
    }
}
