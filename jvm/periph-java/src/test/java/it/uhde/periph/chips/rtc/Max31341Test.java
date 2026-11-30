package it.uhde.periph.chips.rtc;

import it.uhde.periph.connection.MockConnection;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Max31341Test {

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

    private static MockConnection make(int cfg1, int cfg2, int revid) {
        MockConnection c = new MockConnection();
        c.setRegister(0x00, cfg1, cfg2, 0, 0, 0, 0);
        c.setRegister(0x59, revid);
        return c;
    }

    private static void assertWrites(List<byte[]> got, byte[]... want) {
        assertEquals(want.length, got.size(), "write count");
        for (int i = 0; i < want.length; i++) assertArrayEquals(want[i], got.get(i), "write " + i);
    }

    /** Full driver that records waits instead of sleeping. */
    static final class TestRtc extends Max31341Full {
        final List<Long> delays = new ArrayList<>();

        TestRtc(MockConnection c) throws IOException {
            super(c);
        }

        @Override
        protected void sleep(long ms) {
            delays.add(ms);
        }
    }

    @Test
    void initLeavesResetAndStartsOscillator() throws Exception {
        MockConnection c = make(0x0E, 0x08, 0x10);
        new Max31341Minimal(c);
        assertWrites(dataWrites(c, 0), bytes(0x00, 0x07), bytes(0x01, 0x0C));
    }

    @Test
    void initRunningNoWrite() throws Exception {
        MockConnection c = make(0x07, 0x0C, 0x10);
        new Max31341Minimal(c);
        assertWrites(dataWrites(c, 0));
    }

    @Test
    void initWrongRevision() {
        assertThrows(IOException.class, () -> new Max31341Minimal(make(0x0E, 0x0C, 0x20)));
    }

    @Test
    void datetime() throws Exception {
        MockConnection c = make(0x07, 0x0C, 0x10);
        TestRtc rtc = new TestRtc(c);
        c.setRegister(0x06, 0x07, 0x45, 0x13, 0x01, 0x30, 0x11, 0x26);
        assertEquals(new Max31341Minimal.DateTime(2026, 11, 30, 1, 13, 45, 7), rtc.getDatetime());
        c.setRegister(0x0B, 0x82, 0x05);
        assertEquals(2105, rtc.getDatetime().year());
        int from = c.writes().size();
        rtc.setDatetime(2026, 11, 30, 1, 23, 59, 58);
        assertWrites(dataWrites(c, from), bytes(0x06, 0x58, 0x59, 0x23, 0x01, 0x30, 0x11, 0x26),
                bytes(0x01, 0x0E), bytes(0x01, 0x0C));
        assertEquals(List.of(10L), rtc.delays);
        from = c.writes().size();
        rtc.setDatetime(2199, 12, 31, 7, 0, 0, 0);
        assertArrayEquals(bytes(0x06, 0x00, 0x00, 0x00, 0x07, 0x31, 0x92, 0x99), dataWrites(c, from).get(0));
        from = c.writes().size();
        assertThrows(IllegalArgumentException.class, () -> rtc.setDatetime(1999, 1, 1, 1, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> rtc.setDatetime(2200, 1, 1, 1, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> rtc.setDatetime(2026, 13, 1, 1, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> rtc.setDatetime(2026, 1, 1, 0, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> rtc.setDatetime(2026, 1, 1, 1, 24, 0, 0));
        assertWrites(dataWrites(c, from));
    }

    @Test
    void flagBookkeeping() throws Exception {
        MockConnection c = make(0x07, 0x0C, 0x10);
        Max31341Full rtc = new Max31341Full(c);
        c.setRegister(0x05, Max31341Full.STATUS_OSC_STOP | Max31341Full.SOURCE_ALARM1);
        assertTrue(rtc.oscillatorStopped());
        c.setRegister(0x05, 0);
        assertFalse(rtc.oscillatorStopped());
        assertTrue(rtc.alarmFlag(1));
        assertFalse(rtc.alarmFlag(1));
        c.setRegister(0x05, Max31341Full.SOURCE_TIMER);
        assertFalse(rtc.alarmFlag(2));
        c.setRegister(0x05, Max31341Full.SOURCE_ALARM2);
        assertEquals(Max31341Full.SOURCE_TIMER | Max31341Full.SOURCE_ALARM2, rtc.clearFlags());
        c.setRegister(0x05, 0);
        assertEquals(0, rtc.pollInterrupt());
    }

    @Test
    void oscillatorAndReset() throws Exception {
        MockConnection c = make(0x07, 0x0C, 0x10);
        Max31341Full rtc = new Max31341Full(c);
        int from = c.writes().size();
        rtc.stopOscillator();
        rtc.startOscillator();
        rtc.softReset();
        assertWrites(dataWrites(c, from), bytes(0x00, 0x0F), bytes(0x00, 0x07), bytes(0x00, 0x06), bytes(0x00, 0x07));
    }

    @Test
    void alarms() throws Exception {
        MockConnection c = make(0x07, 0x0C, 0x10);
        Max31341Full rtc = new Max31341Full(c);
        int from = c.writes().size();
        Max31341Full.Alarm hms = new Max31341Full.Alarm(30, 15, 7, null, null);
        rtc.setAlarm(1, hms);
        assertArrayEquals(bytes(0x0D, 0x30, 0x15, 0x07, 0x80), dataWrites(c, from).get(0));
        assertEquals(0x01, reg(c, 0x04) & 0x01);
        assertEquals(hms, rtc.getAlarm(1));
        from = c.writes().size();
        Max31341Full.Alarm day = new Max31341Full.Alarm(0, 0, 12, 5, null);
        rtc.setAlarm(1, day);
        assertArrayEquals(bytes(0x0D, 0x00, 0x00, 0x12, 0x45), dataWrites(c, from).get(0));
        assertEquals(day, rtc.getAlarm(1));
        from = c.writes().size();
        rtc.setAlarm(1, new Max31341Full.Alarm(null, null, null, null, null));
        assertArrayEquals(bytes(0x0D, 0x80, 0x80, 0x80, 0x80), dataWrites(c, from).get(0));
        from = c.writes().size();
        Max31341Full.Alarm date = new Max31341Full.Alarm(null, 5, 6, null, 31);
        rtc.setAlarm(2, date);
        assertArrayEquals(bytes(0x11, 0x05, 0x06, 0x31), dataWrites(c, from).get(0));
        assertEquals(0x02, reg(c, 0x04) & 0x02);
        assertEquals(date, rtc.getAlarm(2));
        rtc.disableAlarm(2);
        assertEquals(0x01, reg(c, 0x04) & 0x03);
        assertThrows(IllegalArgumentException.class, () -> rtc.setAlarm(3, new Max31341Full.Alarm(null, null, null, null, null)));
        assertThrows(IllegalArgumentException.class, () -> rtc.setAlarm(2, new Max31341Full.Alarm(1, null, null, null, null)));
        assertThrows(IllegalArgumentException.class, () -> rtc.setAlarm(1, new Max31341Full.Alarm(null, 1, null, null, null)));
        assertThrows(IllegalArgumentException.class, () -> rtc.setAlarm(1, new Max31341Full.Alarm(0, 0, 0, 1, 1)));
        assertThrows(IllegalArgumentException.class, () -> rtc.setAlarm(1, new Max31341Full.Alarm(60, null, null, null, null)));
        assertThrows(IllegalArgumentException.class, () -> rtc.setAlarm(2, new Max31341Full.Alarm(null, 0, 0, 8, null)));
        assertThrows(IllegalArgumentException.class, () -> rtc.getAlarm(0));
        assertThrows(IllegalArgumentException.class, () -> rtc.alarmFlag(3));
    }

    @Test
    void squareWaveAndExternalClock() throws Exception {
        MockConnection c = make(0x07, 0x0C, 0x10);
        Max31341Full rtc = new Max31341Full(c);
        rtc.setSquareWave(1);
        assertEquals(0x01, reg(c, 0x00));
        rtc.setSquareWave(8192);
        assertEquals(0x05, reg(c, 0x00));
        rtc.setSquareWave(null);
        assertEquals(0x45, reg(c, 0x00));
        assertThrows(IllegalArgumentException.class, () -> rtc.setSquareWave(2));
        c.setRegister(0x00, 0x07);
        rtc.setExternalClock(50);
        assertEquals(0x97, reg(c, 0x00));
        assertEquals(0x01, reg(c, 0x58));
        rtc.setExternalClock(1);
        assertEquals(0x87, reg(c, 0x00));
        assertEquals(0x00, reg(c, 0x58));
        rtc.setExternalClock(null);
        assertEquals(0x07, reg(c, 0x00));
        assertEquals(0x02, reg(c, 0x58));
        assertThrows(IllegalArgumentException.class, () -> rtc.setExternalClock(100));
    }

    @Test
    void timer() throws Exception {
        MockConnection c = make(0x07, 0x0C, 0x10);
        Max31341Full rtc = new Max31341Full(c);
        int from = c.writes().size();
        rtc.setTimer(32, 16, true);
        assertWrites(dataWrites(c, from), bytes(0x03, 0x07), bytes(0x15, 32), bytes(0x03, 0x17));
        rtc.pauseTimer();
        assertEquals(0x37, reg(c, 0x03));
        rtc.resumeTimer();
        assertEquals(0x17, reg(c, 0x03));
        rtc.stopTimer();
        assertEquals(0x07, reg(c, 0x03));
        c.setRegister(0x14, 0x2A);
        assertEquals(0x2A, rtc.readTimer());
        assertThrows(IllegalArgumentException.class, () -> rtc.setTimer(0, 16, false));
        assertThrows(IllegalArgumentException.class, () -> rtc.setTimer(256, 16, false));
        assertThrows(IllegalArgumentException.class, () -> rtc.setTimer(10, 100, false));
    }

    @Test
    void analogPowerAndInputs() throws Exception {
        MockConnection c = make(0x07, 0x0C, 0x10);
        Max31341Full rtc = new Max31341Full(c);
        c.setRegister(0x56, 0x0D);
        rtc.setComparator(2.0, true);
        assertEquals(0x0C, reg(c, 0x56));
        assertEquals(0x20, reg(c, 0x01) & 0x30);
        assertEquals(0x40, reg(c, 0x02) & 0x40);
        rtc.setComparator(1.3, false);
        assertEquals(0x00, reg(c, 0x01) & 0x30);
        assertEquals(0x00, reg(c, 0x02) & 0x40);
        assertThrows(IllegalArgumentException.class, () -> rtc.setComparator(1.5, false));
        rtc.setPowerManagement(null);
        assertEquals(0x01, reg(c, 0x56));
        rtc.setPowerManagement(true);
        assertEquals(0x0D, reg(c, 0x56));
        rtc.setPowerManagement(false);
        assertEquals(0x05, reg(c, 0x56));
        rtc.setTrickleCharger(3, false);
        assertEquals(0x08, reg(c, 0x57));
        rtc.setTrickleCharger(11, true);
        assertEquals(0x0F, reg(c, 0x57));
        rtc.setTrickleCharger(null, false);
        assertEquals(0x00, reg(c, 0x57));
        assertThrows(IllegalArgumentException.class, () -> rtc.setTrickleCharger(4, false));
        rtc.setDigitalInterruptPolarity(true);
        assertEquals(0x20, reg(c, 0x02) & 0x20);
        rtc.setDigitalInterruptPolarity(false);
        assertEquals(0x00, reg(c, 0x02) & 0x20);
        c.setRegister(0x01, 0x0C);
        rtc.setTimeout(false);
        assertEquals(0x04, reg(c, 0x01));
        rtc.setTimeout(true);
        assertEquals(0x0C, reg(c, 0x01));
        int from = c.writes().size();
        rtc.enterDataRetention();
        rtc.exitDataRetention();
        assertWrites(dataWrites(c, from), bytes(0x01, 0x4C), bytes(0x00, 0x0F), bytes(0x01, 0x0C), bytes(0x00, 0x07));
    }

    @Test
    void ramRevisionAndInterrupts() throws Exception {
        MockConnection c = make(0x07, 0x0C, 0x10);
        Max31341Full rtc = new Max31341Full(c);
        int from = c.writes().size();
        rtc.writeRam(60, bytes('a', 'b', 'c', 'd'));
        assertWrites(dataWrites(c, from), bytes(0x52, 'a', 'b', 'c', 'd'));
        assertArrayEquals(bytes('a', 'b', 'c', 'd'), rtc.readRam(60, 4));
        assertThrows(IllegalArgumentException.class, () -> rtc.readRam(61, 4));
        assertThrows(IllegalArgumentException.class, () -> rtc.readRam(64, 1));
        assertThrows(IllegalArgumentException.class, () -> rtc.readRam(0, 0));
        assertThrows(IllegalArgumentException.class, () -> rtc.writeRam(63, bytes(1, 2)));
        assertEquals(1, rtc.revision());
        c.setRegister(0x00, 0x07);
        c.setRegister(0x04, 0x00);
        rtc.enableInterrupt(Max31341Full.SOURCE_TIMER | Max31341Full.SOURCE_DIGITAL | Max31341Full.SOURCE_ANALOG);
        assertEquals(0x34, reg(c, 0x04));
        assertEquals(0x47, reg(c, 0x00));
        rtc.disableInterrupt(Max31341Full.SOURCE_DIGITAL);
        assertEquals(0x24, reg(c, 0x04));
        assertThrows(IllegalArgumentException.class, () -> rtc.enableInterrupt(0));
        assertThrows(IllegalArgumentException.class, () -> rtc.enableInterrupt(0x08));
        assertThrows(IllegalArgumentException.class, () -> rtc.disableInterrupt(0x40));
    }
}
