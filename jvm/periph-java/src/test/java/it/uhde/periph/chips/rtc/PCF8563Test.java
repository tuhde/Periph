package it.uhde.periph.chips.rtc;

import it.uhde.periph.connection.MockConnection;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PCF8563Test {

    private static int lastWrite(MockConnection c, int reg) {
        int value = -1;
        for (byte[] w : c.writes()) {
            if (w.length == 2 && (w[0] & 0xFF) == reg) value = w[1] & 0xFF;
        }
        return value;
    }

    private static int reg(MockConnection c, int reg) {
        Integer v = c.registers().get(reg);
        return v == null ? 0 : v;
    }

    private static List<byte[]> dataWrites(MockConnection c, int from) {
        return c.writes().subList(from, c.writes().size()).stream()
                .filter(w -> w.length > 1).collect(Collectors.toList());
    }

    @Test
    void constructorWritesNothing() throws Exception {
        MockConnection connection = new MockConnection();
        new PCF8563Minimal(connection);
        assertTrue(dataWrites(connection, 0).isEmpty());
    }

    @Test
    void datetimeDecodeAndSingleBurst() throws Exception {
        MockConnection connection = new MockConnection();
        // 2026-09-23 Wednesday(3) 14:30:45; VL and C set.
        connection.setRegister(0x02, 0xC5, 0x30, 0x14, 0x23, 0x03, 0x89, 0x26);
        PCF8563Minimal rtc = new PCF8563Minimal(connection);
        assertEquals(new PCF8563Minimal.DateTime(2026, 9, 23, 3, 14, 30, 45), rtc.getDatetime());

        int before = connection.writes().size();
        rtc.setDatetime(2026, 12, 31, 4, 23, 59, 58);
        List<byte[]> w = dataWrites(connection, before);
        assertEquals(1, w.size());
        assertArrayEquals(new byte[]{0x02, 0x58, 0x59, 0x23, 0x31, 0x04, 0x12, 0x26}, w.get(0));

        int n = connection.writes().size();
        assertThrows(IllegalArgumentException.class, () -> rtc.setDatetime(2100, 1, 1, 5, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> rtc.setDatetime(1999, 1, 1, 5, 0, 0, 0));
        assertEquals(n, connection.writes().size());
    }

    @Test
    void voltageLowAndStop() throws Exception {
        MockConnection connection = new MockConnection();
        PCF8563Full rtc = new PCF8563Full(connection);
        connection.setRegister(0x02, 0xD9);
        assertFalse(rtc.clockValid());
        rtc.clearVl();
        assertEquals(0x59, reg(connection, 0x02));
        assertTrue(rtc.clockValid());

        connection.setRegister(0x00, 0x88); // TEST1, TESTC
        rtc.stop();
        assertEquals(0x28, reg(connection, 0x00));
        rtc.start();
        assertEquals(0x08, reg(connection, 0x00));
    }

    @Test
    void alarmRoundTripAndDisable() throws Exception {
        MockConnection connection = new MockConnection();
        PCF8563Full rtc = new PCF8563Full(connection);
        connection.setRegister(0x01, 0x0E); // AF, TF, AIE
        rtc.setAlarm(new PCF8563Full.Alarm(45, null, null, 6));
        assertEquals(0x45, reg(connection, 0x09));
        assertEquals(0x80, reg(connection, 0x0A));
        assertEquals(0x80, reg(connection, 0x0B));
        assertEquals(0x06, reg(connection, 0x0C));
        assertEquals(new PCF8563Full.Alarm(45, null, null, 6), rtc.getAlarm());
        assertEquals(0x06, lastWrite(connection, 0x01)); // AF cleared, TF and AIE kept

        connection.setRegister(0x01, 0x02);
        rtc.disableAlarm();
        for (int r = 0x09; r <= 0x0C; r++) assertEquals(0x80, reg(connection, r));
        assertEquals(0x0C, lastWrite(connection, 0x01));
        assertEquals(new PCF8563Full.Alarm(null, null, null, null), rtc.getAlarm());
    }

    @Test
    void timer() throws Exception {
        MockConnection connection = new MockConnection();
        PCF8563Full rtc = new PCF8563Full(connection);
        rtc.configureTimer(30, PCF8563Full.SourceClock.HZ_1, true);
        assertEquals(30, reg(connection, 0x0F));
        assertEquals(0x82, reg(connection, 0x0E));
        assertEquals(0x1C, reg(connection, 0x01));
        rtc.configureTimer(3, PCF8563Full.SourceClock.HZ_1_60);
        assertEquals(0x83, reg(connection, 0x0E));
        assertEquals(0x0C, reg(connection, 0x01));
        rtc.disableTimer();
        assertEquals(0x03, reg(connection, 0x0E));
        connection.setRegister(0x0F, 17);
        assertEquals(17, rtc.readTimer());
        assertThrows(IllegalArgumentException.class, () -> rtc.configureTimer(0, PCF8563Full.SourceClock.HZ_1));
    }

    @Test
    void clockOutputAndCentury() throws Exception {
        MockConnection connection = new MockConnection();
        PCF8563Full rtc = new PCF8563Full(connection);
        rtc.setClockOutput(1);
        assertEquals(0x83, reg(connection, 0x0D));
        rtc.setClockOutput(1024);
        assertEquals(0x81, reg(connection, 0x0D));
        rtc.setClockOutput(32768);
        assertEquals(0x80, reg(connection, 0x0D));
        rtc.setClockOutput(null);
        assertEquals(0x00, reg(connection, 0x0D));
        assertThrows(IllegalArgumentException.class, () -> rtc.setClockOutput(2048));

        connection.setRegister(0x07, 0x12);
        rtc.setCentury(1);
        assertEquals(0x92, reg(connection, 0x07));
        rtc.setCentury(0);
        assertEquals(0x12, reg(connection, 0x07));
    }

    @Test
    void flagsAndInterrupts() throws Exception {
        MockConnection connection = new MockConnection();
        PCF8563Full rtc = new PCF8563Full(connection);
        connection.setRegister(0x01, 0x1F);
        assertTrue(rtc.alarmFlag());
        assertTrue(rtc.timerFlag());
        rtc.clearAlarmFlag();
        assertEquals(0x17, lastWrite(connection, 0x01));
        connection.setRegister(0x01, 0x1F);
        rtc.clearTimerFlag();
        assertEquals(0x1B, lastWrite(connection, 0x01));

        connection.setRegister(0x01, 0x1B);
        assertEquals(PCF8563Full.SOURCE_ALARM, rtc.pollInterrupt());
        assertEquals(0x17, lastWrite(connection, 0x01));
        connection.setRegister(0x01, 0x0C);
        assertEquals(PCF8563Full.SOURCE_ALARM | PCF8563Full.SOURCE_TIMER, rtc.pollInterrupt());
        assertEquals(0x00, lastWrite(connection, 0x01));
        connection.setRegister(0x01, 0x03);
        int before = connection.writes().size();
        assertEquals(0, rtc.pollInterrupt());
        assertTrue(dataWrites(connection, before).isEmpty());

        connection.setRegister(0x01, 0x00);
        rtc.enableInterrupt(PCF8563Full.SOURCE_ALARM | PCF8563Full.SOURCE_TIMER);
        assertEquals(0x0F, reg(connection, 0x01));
        connection.setRegister(0x01, 0x13);
        rtc.disableInterrupt(PCF8563Full.SOURCE_ALARM);
        assertEquals(0x1D, reg(connection, 0x01));
    }
}
