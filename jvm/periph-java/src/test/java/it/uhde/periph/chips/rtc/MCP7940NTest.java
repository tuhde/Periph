package it.uhde.periph.chips.rtc;

import it.uhde.periph.connection.EdgeHandler;
import it.uhde.periph.connection.EdgeTrigger;
import it.uhde.periph.connection.InputPin;
import it.uhde.periph.connection.MockConnection;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MCP7940NTest {

    private static int reg(MockConnection c, int reg) {
        Integer v = c.registers().get(reg);
        return v == null ? 0 : v;
    }

    private static int[] regs(MockConnection c, int start, int n) {
        int[] out = new int[n];
        for (int i = 0; i < n; i++) out[i] = reg(c, start + i);
        return out;
    }

    private static List<byte[]> dataWrites(MockConnection c) {
        List<byte[]> out = new ArrayList<>();
        for (byte[] w : c.writes()) if (w.length >= 2) out.add(w);
        return out;
    }

    private static byte[] bytes(int... v) {
        byte[] b = new byte[v.length];
        for (int i = 0; i < v.length; i++) b[i] = (byte) v[i];
        return b;
    }

    private static MockConnection make() {
        MockConnection c = new MockConnection();
        c.setRegister(0x00, new int[0x20]);
        c.setRegister(0x07, 0x80);
        return c;
    }

    private static MCP7940NFull.Alarm alarm(int s, int mi, int h, int wd, int d, int mo, MCP7940NFull.AlarmMatch m,
                                            boolean high) {
        return new MCP7940NFull.Alarm(s, mi, h, wd, d, mo, m, high);
    }

    static final class FakePin implements InputPin {
        EdgeHandler handler;
        EdgeTrigger trigger;

        @Override public void onEdge(EdgeHandler h, EdgeTrigger t) { handler = h; trigger = t; }
        @Override public void offEdge(EdgeHandler h) { handler = null; }
        @Override public boolean isHigh() { return true; }
        @Override public void close() {}
    }

    @Test
    void initReadsOnly() throws IOException {
        MockConnection c = make();
        new MCP7940NMinimal(c);
        assertTrue(dataWrites(c).isEmpty());
        assertEquals(2, c.writes().size());
    }

    @Test
    void datetime() throws IOException {
        MockConnection c = make();
        c.setRegister(0x00, 0x87, 0x45, 0x13, 0x29, 0x29, 0x11, 0x26);
        MCP7940NMinimal rtc = new MCP7940NMinimal(c);
        assertEquals(new MCP7940NMinimal.DateTime(2026, 11, 29, 0, 13, 45, 7), rtc.getDatetime());
        c.setRegister(0x03, 0x07);
        assertEquals(6, rtc.getDatetime().weekday());
        c.setRegister(0x02, 0x52);
        assertEquals(0, rtc.getDatetime().hour());
        c.setRegister(0x02, 0x72);
        assertEquals(12, rtc.getDatetime().hour());
        c.setRegister(0x02, 0x71);
        assertEquals(23, rtc.getDatetime().hour());

        c.setRegister(0x03, 0x1B);
        c.writes().clear();
        rtc.setDatetime(2027, 1, 2, 6, 23, 59, 58);
        List<byte[]> w = dataWrites(c);
        assertEquals(1, w.size());
        assertArrayEquals(bytes(0x00, 0xD8, 0x59, 0x23, 0x0F, 0x02, 0x01, 0x27), w.get(0));
        c.writes().clear();
        assertThrows(IllegalArgumentException.class, () -> rtc.setDatetime(2100, 1, 1, 0, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> rtc.setDatetime(2027, 1, 1, 7, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> rtc.setDatetime(2027, 13, 1, 0, 0, 0, 0));
        assertTrue(c.writes().isEmpty());
    }

    @Test
    void oscillatorBatteryPowerFail() throws IOException {
        MockConnection c = make();
        MCP7940NFull rtc = new MCP7940NFull(c);
        c.setRegister(0x00, 0x45);
        c.setRegister(0x03, 0x34);
        assertTrue(rtc.oscillatorRunning());
        rtc.startOscillator();
        assertEquals(0xC5, reg(c, 0x00));
        rtc.stopOscillator();
        assertEquals(0x45, reg(c, 0x00));
        c.setRegister(0x03, 0x14);
        assertTrue(rtc.powerFailed());
        rtc.enableBattery(true);
        assertEquals(0x0C, reg(c, 0x03));
        rtc.enableBattery(false);
        assertEquals(0x04, reg(c, 0x03));
        c.setRegister(0x03, 0x1C);
        rtc.clearPowerFail();
        assertEquals(0x0C, reg(c, 0x03));
        c.setRegister(0x05, 0x22);
        assertTrue(rtc.isLeapYear());
        c.setRegister(0x05, 0x02);
        assertFalse(rtc.isLeapYear());
        c.setRegister(0x18, 0x26, 0x09, 0x14, 0x63, 0x05, 0x69, 0x15, 0x63);
        MCP7940NFull.PowerFailTimes t = rtc.readPowerFailTimes();
        assertEquals(new MCP7940NFull.PowerFailTime(3, 14, 9, 26), t.powerDown());
        assertEquals(new MCP7940NFull.PowerFailTime(3, 15, 21, 5), t.powerUp());
    }

    @Test
    void alarms() throws IOException {
        MockConnection c = make();
        MCP7940NFull rtc = new MCP7940NFull(c);
        rtc.setAlarm(0, alarm(30, 15, 7, 1, 24, 12, MCP7940NFull.AlarmMatch.ALL, false));
        assertArrayEquals(new int[]{0x30, 0x15, 0x07, 0x72, 0x24, 0x12}, regs(c, 0x0A, 6));
        assertEquals(0x90, reg(c, 0x07));
        assertEquals(new MCP7940NFull.AlarmStatus(30, 15, 7, 1, 24, 12, MCP7940NFull.AlarmMatch.ALL, false, false, true),
                rtc.getAlarm(0));
        c.setRegister(0x0D, 0x7A);
        rtc.setAlarm(1, alarm(5, 0, 0, 0, 1, 1, MCP7940NFull.AlarmMatch.SECONDS, true));
        assertArrayEquals(new int[]{0x05, 0x00, 0x00, 0x01, 0x01, 0x01}, regs(c, 0x11, 6));
        assertEquals(0xFA, reg(c, 0x0D));
        assertEquals(0xB0, reg(c, 0x07));
        MCP7940NFull.AlarmMatch[] ms = {MCP7940NFull.AlarmMatch.SECONDS, MCP7940NFull.AlarmMatch.MINUTES,
                MCP7940NFull.AlarmMatch.HOURS, MCP7940NFull.AlarmMatch.WEEKDAY, MCP7940NFull.AlarmMatch.DATE};
        for (int code = 0; code < ms.length; code++) {
            rtc.setAlarm(0, alarm(0, 0, 0, 0, 1, 1, ms[code], false));
            assertEquals(code, (reg(c, 0x0D) & 0x70) >> 4);
        }
        c.setRegister(0x0D, 0x51);
        assertNull(rtc.getAlarm(0).match());
        c.writes().clear();
        assertThrows(IllegalArgumentException.class, () -> rtc.setAlarm(2, alarm(0, 0, 0, 0, 1, 1, MCP7940NFull.AlarmMatch.ALL, false)));
        assertThrows(IllegalArgumentException.class, () -> rtc.setAlarm(0, alarm(0, 0, 24, 0, 1, 1, MCP7940NFull.AlarmMatch.ALL, false)));
        assertThrows(IllegalArgumentException.class, () -> rtc.setAlarm(0, alarm(0, 0, 0, 7, 1, 1, MCP7940NFull.AlarmMatch.ALL, false)));
        assertThrows(IllegalArgumentException.class, () -> rtc.setAlarm(0, alarm(0, 0, 0, 0, 0, 1, MCP7940NFull.AlarmMatch.ALL, false)));
        assertThrows(IllegalArgumentException.class, () -> rtc.setAlarm(0, alarm(0, 0, 0, 0, 1, 1, null, false)));
        assertTrue(c.writes().isEmpty());
        c.setRegister(0x0D, 0x7B);
        assertTrue(rtc.alarmFlag(0));
        assertFalse(rtc.alarmFlag(1));
        rtc.clearAlarmFlag(0);
        assertEquals(0x73, reg(c, 0x0D));
        c.setRegister(0x07, 0xB0);
        rtc.disableAlarm(1);
        assertEquals(0x90, reg(c, 0x07));
        assertThrows(IllegalArgumentException.class, () -> rtc.alarmFlag(2));
    }

    @Test
    void mfpTrimSram() throws IOException {
        MockConnection c = make();
        MCP7940NFull rtc = new MCP7940NFull(c);
        c.setRegister(0x07, 0xB4);
        rtc.setSquareWave(4096);
        assertEquals(0xC1, reg(c, 0x07));
        rtc.setSquareWave(64);
        assertEquals(0xC4, reg(c, 0x07));
        rtc.setSquareWave(1);
        assertEquals(0xC0, reg(c, 0x07));
        rtc.setSquareWave(null);
        assertEquals(0x80, reg(c, 0x07));
        assertThrows(IllegalArgumentException.class, () -> rtc.setSquareWave(2));
        rtc.setOutput(false);
        assertEquals(0x00, reg(c, 0x07));
        rtc.setOutput(true);
        rtc.useExternalClock(true);
        assertEquals(0x88, reg(c, 0x07));
        rtc.useExternalClock(false);

        rtc.setTrim(10.0, false);
        assertEquals(0x8A, reg(c, 0x08));
        assertEquals(10 * MCP7940NFull.TRIM_FINE_PPM, rtc.getTrim(), 1e-9);
        rtc.setTrim(-5.2, false);
        assertEquals(0x05, reg(c, 0x08));
        rtc.setTrim(2 * MCP7940NFull.TRIM_COARSE_PPM, true);
        assertEquals(0x82, reg(c, 0x08));
        assertEquals(0x84, reg(c, 0x07));
        assertEquals(2 * MCP7940NFull.TRIM_COARSE_PPM, rtc.getTrim(), 1e-6);
        assertThrows(IllegalArgumentException.class, () -> rtc.setTrim(130, false));
        rtc.setTrim(-129, false);
        assertEquals(1.0173, MCP7940NFull.TRIM_FINE_PPM, 1e-4);

        rtc.writeSram(0, bytes(1, 2, 3));
        assertArrayEquals(new int[]{1, 2, 3}, regs(c, 0x20, 3));
        assertArrayEquals(bytes(2, 3), rtc.readSram(1, 2));
        rtc.writeSram(63, bytes(0xAA));
        assertEquals(0xAA, reg(c, 0x5F));
        assertThrows(IllegalArgumentException.class, () -> rtc.readSram(64, 1));
        assertThrows(IllegalArgumentException.class, () -> rtc.readSram(60, 5));
        assertThrows(IllegalArgumentException.class, () -> rtc.writeSram(63, bytes(0, 0)));
        assertThrows(IllegalArgumentException.class, () -> rtc.readSram(0, 0));
    }

    @Test
    void interrupts() throws IOException {
        MockConnection c = make();
        MCP7940NFull rtc = new MCP7940NFull(c);
        c.setRegister(0x07, 0x40);
        rtc.enableInterrupt(MCP7940NFull.SOURCE_ALARM0 | MCP7940NFull.SOURCE_ALARM1);
        assertEquals(0x30, reg(c, 0x07));
        rtc.disableInterrupt(MCP7940NFull.SOURCE_ALARM1);
        assertEquals(0x10, reg(c, 0x07));
        assertThrows(IllegalArgumentException.class, () -> rtc.enableInterrupt(0));
        assertThrows(IllegalArgumentException.class, () -> rtc.disableInterrupt(4));
        c.setRegister(0x0D, 0xF9);
        c.setRegister(0x14, 0x09);
        assertEquals(MCP7940NFull.SOURCE_ALARM0 | MCP7940NFull.SOURCE_ALARM1, rtc.pollInterrupt());
        assertEquals(0xF1, reg(c, 0x0D));
        assertEquals(0x01, reg(c, 0x14));
        assertEquals(0, rtc.pollInterrupt());

        FakePin pin = new FakePin();
        List<Integer> got = new ArrayList<>();
        c.setRegister(0x0D, 0x80);
        rtc.onInterrupt(got::add, pin);
        assertEquals(EdgeTrigger.RISING, pin.trigger);
        c.setRegister(0x14, 0x08);
        pin.handler.onEdge();
        assertEquals(List.of(MCP7940NFull.SOURCE_ALARM1), got);
        rtc.offInterrupt();
        assertNull(pin.handler);
        c.setRegister(0x0D, 0x00);
        rtc.onInterrupt(got::add, pin);
        assertEquals(EdgeTrigger.FALLING, pin.trigger);
        rtc.offInterrupt();
    }
}
