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

class Ds1371Test {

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

    private static MockConnection make(int control, int status) {
        MockConnection c = new MockConnection();
        c.setRegister(0x00, 0, 0, 0, 0, 0, 0, 0, control, status);
        return c;
    }

    private static void assertWrites(List<byte[]> got, byte[]... want) {
        assertEquals(want.length, got.size());
        for (int i = 0; i < want.length; i++) assertArrayEquals(want[i], got.get(i), "write " + i);
    }

    @Test
    void constructorReadsOnly() throws Exception {
        MockConnection c = make(0x06, 0x80);
        new Ds1371Full(c);
        assertEquals(1, c.writes().size());
        assertArrayEquals(new byte[]{0x08}, c.writes().get(0));
    }

    @Test
    void calendarConversion() {
        assertEquals(new Ds1371Minimal.DateTime(1970, 1, 1, 4, 0, 0, 0), Ds1371Minimal.secondsToDatetime(0));
        assertEquals(new Ds1371Minimal.DateTime(2038, 1, 19, 2, 3, 14, 7), Ds1371Minimal.secondsToDatetime(0x7FFFFFFFL));
        assertEquals(new Ds1371Minimal.DateTime(2106, 2, 7, 7, 6, 28, 15), Ds1371Minimal.secondsToDatetime(0xFFFFFFFFL));
        assertEquals(new Ds1371Minimal.DateTime(2000, 2, 29, 2, 0, 0, 0), Ds1371Minimal.secondsToDatetime(951782400L));
        assertEquals(1798804800L, Ds1371Minimal.datetimeToSeconds(2027, 1, 1, 12, 0, 0));
        assertEquals(0xFFFFFFFFL, Ds1371Minimal.datetimeToSeconds(2106, 2, 7, 6, 28, 15));
        assertThrows(IllegalArgumentException.class, () -> Ds1371Minimal.datetimeToSeconds(2106, 2, 7, 6, 28, 16));
        assertThrows(IllegalArgumentException.class, () -> Ds1371Minimal.datetimeToSeconds(2027, 2, 29, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> Ds1371Minimal.datetimeToSeconds(1969, 12, 31, 0, 0, 0));
    }

    @Test
    void counterAndDatetime() throws Exception {
        MockConnection c = make(0x06, 0x80);
        c.setRegister(0x00, 0x80, 0x1C, 0x3E, 0x6B);
        Ds1371Minimal rtc = new Ds1371Minimal(c);
        assertEquals(0x6B3E1C80L, rtc.getSeconds());
        c.setRegister(0x00, 0xFF, 0xFF, 0xFF, 0xFF);
        assertEquals(0xFFFFFFFFL, rtc.getSeconds());

        int before = c.writes().size();
        rtc.setSeconds(0x12345678L);
        assertWrites(dataWrites(c, before), bytes(0x00, 0x78, 0x56, 0x34, 0x12), bytes(0x08, 0x01));
        assertThrows(IllegalArgumentException.class, () -> rtc.setSeconds(-1));
        assertThrows(IllegalArgumentException.class, () -> rtc.setSeconds(1L << 32));

        c.setRegister(0x00, 0xC0, 0x87, 0x37, 0x6B);
        assertEquals(new Ds1371Minimal.DateTime(2027, 1, 1, 5, 11, 2, 24), rtc.getDatetime());
        rtc.setDatetime(2027, 1, 1, 5, 12, 0, 0);
        assertEquals(1798804800L, rtc.getSeconds());
        assertThrows(IllegalArgumentException.class, () -> rtc.setDatetime(2027, 1, 1, 0, 12, 0, 0));
    }

    @Test
    void oscillatorAndSquareWave() throws Exception {
        MockConnection c = make(0x06, 0x81);
        Ds1371Full rtc = new Ds1371Full(c);
        assertTrue(rtc.oscillatorStopped());
        int before = c.writes().size();
        rtc.clearOscillatorFlag();
        assertWrites(dataWrites(c, before), bytes(0x08, 0x01));
        rtc.stopOscillator();
        assertEquals(0x86, reg(c, 0x07));
        rtc.startOscillator();
        assertEquals(0x06, reg(c, 0x07));
        rtc.setSquareWave(4096);
        assertEquals(0x02, reg(c, 0x07));
        rtc.setSquareWave(null);
        assertEquals(0x0A, reg(c, 0x07));
        assertThrows(IllegalArgumentException.class, () -> rtc.setSquareWave(2));
        assertEquals(0x0A, rtc.getControl());
    }

    @Test
    void alarmAndWatchdogSequences() throws Exception {
        MockConnection c = make(0x66, 0x00);
        Ds1371Full rtc = new Ds1371Full(c);
        int before = c.writes().size();
        rtc.setAlarm(5);
        assertWrites(dataWrites(c, before), bytes(0x07, 0x06), bytes(0x04, 5, 0, 0), bytes(0x07, 0x4F));
        rtc.setAlarm(0x123456, false);
        assertEquals(0x4E, reg(c, 0x07));
        assertEquals(0x12, reg(c, 0x06));
        assertThrows(IllegalArgumentException.class, () -> rtc.setAlarm(0));
        assertThrows(IllegalArgumentException.class, () -> rtc.setAlarm(0x1000000));

        c.setRegister(0x07, 0x46);
        before = c.writes().size();
        rtc.setWatchdog(2048);
        assertWrites(dataWrites(c, before), bytes(0x07, 0x26), bytes(0x04, 0x00, 0x08, 0x00), bytes(0x07, 0x6F));
        assertThrows(IllegalArgumentException.class, () -> rtc.setWatchdog(0));
        assertEquals(2048, rtc.getWatchdog());
        before = c.writes().size();
        rtc.feedWatchdog();
        assertEquals(before + 1, c.writes().size());
        assertArrayEquals(new byte[]{0x04}, c.writes().get(before));

        rtc.disableAlarm();
        assertEquals(0x2E, reg(c, 0x07));
        rtc.writeRam(bytes(1, 2, 3));
        assertArrayEquals(bytes(1, 2, 3), rtc.readRam());
        assertThrows(IllegalArgumentException.class, () -> rtc.writeRam(bytes(1, 2)));
    }

    @Test
    void flagsAndInterrupts() throws Exception {
        MockConnection c = make(0x06, 0x81);
        Ds1371Full rtc = new Ds1371Full(c);
        assertTrue(rtc.alarmFlag());
        rtc.clearAlarmFlag();
        assertEquals(0x80, reg(c, 0x08));

        c.setRegister(0x08, 0x01);
        assertEquals(Ds1371Full.STATUS_ALARM, rtc.pollInterrupt());
        assertEquals(0x00, reg(c, 0x08));
        int before = c.writes().size();
        assertEquals(0, rtc.pollInterrupt());
        assertTrue(dataWrites(c, before).isEmpty());
        assertFalse(rtc.alarmFlag());

        c.setRegister(0x07, 0x06);
        before = c.writes().size();
        rtc.enableInterrupt(Ds1371Full.SOURCE_WATCHDOG);
        assertWrites(dataWrites(c, before), bytes(0x07, 0x26), bytes(0x07, 0x6F));
        rtc.enableInterrupt(Ds1371Full.SOURCE_ALARM);
        assertEquals(0x4F, reg(c, 0x07));
        rtc.disableInterrupt(Ds1371Full.SOURCE_ALARM);
        assertEquals(0x06, reg(c, 0x07));
        assertThrows(IllegalArgumentException.class, () -> rtc.enableInterrupt(3));
        assertThrows(IllegalArgumentException.class, () -> rtc.disableInterrupt(0));
    }
}
