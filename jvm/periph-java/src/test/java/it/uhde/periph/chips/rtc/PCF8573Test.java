package it.uhde.periph.chips.rtc;

import it.uhde.periph.connection.EdgeHandler;
import it.uhde.periph.connection.EdgeTrigger;
import it.uhde.periph.connection.InputPin;
import it.uhde.periph.connection.MockConnection;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PCF8573Test {

    private static byte[] b(int... v) {
        byte[] out = new byte[v.length];
        for (int i = 0; i < v.length; i++) out[i] = (byte) v[i];
        return out;
    }

    private static void assertWrites(MockConnection c, byte[]... expected) {
        List<byte[]> w = c.writes();
        assertEquals(expected.length, w.size());
        for (int i = 0; i < expected.length; i++) assertArrayEquals(expected[i], w.get(i));
    }

    @Test
    void constructorNoBusAccess() {
        MockConnection c = new MockConnection();
        new PCF8573Minimal(c);
        new PCF8573Full(c);
        assertTrue(c.writes().isEmpty());
        assertEquals(0x68, PCF8573Minimal.DEFAULT_ADDRESS);
    }

    @Test
    void getAndSetTime() throws Exception {
        MockConnection c = new MockConnection();
        c.setRegister(0x00, 0xD4, 0xB0, 0xE3, 0xE9);  // unused bits set
        PCF8573Minimal rtc = new PCF8573Minimal(c);
        assertEquals(new PCF8573Minimal.Time(9, 23, 14, 30), rtc.getTime());
        rtc.setTime(12, 31, 23, 59);
        assertWrites(c, b(0x00), b(0x00, 0x23, 0x59, 0x31, 0x12), b(0x20));
        assertThrows(IllegalArgumentException.class, () -> rtc.setTime(0, 1, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> rtc.setTime(13, 1, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> rtc.setTime(1, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> rtc.setTime(1, 32, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> rtc.setTime(1, 1, 24, 0));
        assertThrows(IllegalArgumentException.class, () -> rtc.setTime(1, 1, 0, 60));
        assertEquals(3, c.writes().size());
    }

    @Test
    void flagsAndPowerFail() throws Exception {
        MockConnection c = new MockConnection();
        PCF8573Full rtc = new PCF8573Full(c);
        c.setRegister(0x10, 0x01);
        assertTrue(rtc.powerFailed());
        c.setRegister(0x10, 0x1E);
        assertFalse(rtc.powerFailed());
        assertEquals(new PCF8573Full.Flags(true, true, false, true, true), rtc.readFlags());
        c.setRegister(0x10, 0x05);
        assertEquals(new PCF8573Full.Flags(true, false, true, false, false), rtc.readFlags());
        c.setRegister(0x10, 0x02);
        assertTrue(rtc.alarmFlag());
        c.setRegister(0x10, 0x1D);
        assertFalse(rtc.alarmFlag());
        for (byte[] w : c.writes()) assertArrayEquals(b(0x10), w);

        MockConnection c2 = new MockConnection();
        c2.setRegister(0x00, 0x07, 0x45, 0x28, 0x02);
        new PCF8573Full(c2).clearPowerFailed();
        assertWrites(c2, b(0x00), b(0x00, 0x07, 0x45, 0x28, 0x02));
    }

    @Test
    void alarmAndControls() throws Exception {
        MockConnection c = new MockConnection();
        PCF8573Full rtc = new PCF8573Full(c);
        rtc.setAlarm(2, 29, 6, 5);
        assertEquals(new PCF8573Minimal.Time(2, 29, 6, 5), rtc.getAlarm());
        assertThrows(IllegalArgumentException.class, () -> rtc.setAlarm(1, 1, 25, 0));
        rtc.setCompareDate(true);
        rtc.setCompareDate(false);
        rtc.clearAlarmFlag();
        rtc.adjustTime();
        rtc.resetPrescaler();
        rtc.setDay(29);
        assertThrows(IllegalArgumentException.class, () -> rtc.setDay(0));
        assertThrows(IllegalArgumentException.class, () -> rtc.setDay(32));
        assertWrites(c, b(0x04, 0x06, 0x05, 0x29, 0x02), b(0x04), b(0x40), b(0x50), b(0x60),
                b(0x30), b(0x20), b(0x02, 0x29));
    }

    @Test
    void interrupts() throws Exception {
        MockConnection c = new MockConnection();
        PCF8573Full rtc = new PCF8573Full(c);
        c.setRegister(0x10, 0x00);
        assertFalse(rtc.pollInterrupt());
        c.setRegister(0x10, 0x0A);
        assertTrue(rtc.pollInterrupt());
        assertWrites(c, b(0x10), b(0x10), b(0x60));

        final EdgeHandler[] handler = new EdgeHandler[1];
        final EdgeTrigger[] trigger = new EdgeTrigger[1];
        InputPin pin = new InputPin() {
            @Override public void onEdge(EdgeHandler h, EdgeTrigger t) { handler[0] = h; trigger[0] = t; }
            @Override public void offEdge(EdgeHandler h) { handler[0] = null; }
            @Override public boolean isHigh() { return false; }
            @Override public void close() {}
        };
        List<Integer> seen = new ArrayList<>();
        rtc.onInterrupt(seen::add, pin);
        assertEquals(EdgeTrigger.RISING, trigger[0]);
        c.setRegister(0x10, 0x02);
        handler[0].onEdge();
        c.setRegister(0x10, 0x00);
        handler[0].onEdge();
        assertEquals(List.of(0x02), seen);
        rtc.offInterrupt();
        assertNull(handler[0]);
    }
}
