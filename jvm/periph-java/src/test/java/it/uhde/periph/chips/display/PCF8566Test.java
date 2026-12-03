package it.uhde.periph.chips.display;

import it.uhde.periph.connection.MockConnection;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PCF8566Test {

    private static byte[] b(int... v) {
        byte[] out = new byte[v.length];
        for (int i = 0; i < v.length; i++) out[i] = (byte) v[i];
        return out;
    }

    private static byte[] zeros(int first, int n) {
        byte[] out = new byte[1 + n];
        out[0] = (byte) first;
        return out;
    }

    private static byte[] init() {
        byte[] out = new byte[14];
        out[0] = (byte) 0xC8;
        return out;
    }

    private static byte[] last(MockConnection c) {
        var w = c.writes();
        return w.get(w.size() - 1);
    }

    @Test
    void minimal() throws Exception {
        MockConnection c = new MockConnection();
        PCF8566Minimal lcd = new PCF8566Minimal(c);
        assertEquals(1, c.writes().size());
        assertArrayEquals(init(), c.writes().get(0));

        lcd.clear();
        assertArrayEquals(zeros(0x00, 12), last(c));
        lcd.writeRaw(5, b(0xAB, 0xCD));
        assertArrayEquals(b(0x05, 0xAB, 0xCD), last(c));
        lcd.writeRaw(23, b(0x01));
        assertArrayEquals(b(0x17, 0x01), last(c));
        int n = c.writes().size();
        lcd.writeRaw(3, new byte[0]);
        assertEquals(n, c.writes().size());
        assertThrows(IllegalArgumentException.class, () -> lcd.writeRaw(24, b(1)));
        assertThrows(IllegalArgumentException.class, () -> lcd.writeRaw(-1, b(1)));

        lcd.setDigit7seg(3, PCF8566Minimal.SEVEN_SEG[7]);
        assertArrayEquals(b(0x06, 0xE0), last(c));
        lcd.setDigit7seg(11, PCF8566Minimal.SEVEN_SEG[8] | PCF8566Minimal.SEG_DP);
        assertArrayEquals(b(0x16, 0xFF), last(c));
        assertThrows(IllegalArgumentException.class, () -> lcd.setDigit7seg(12, 0));
    }

    @Test
    void fullModes() throws Exception {
        MockConnection c = new MockConnection();
        PCF8566Full lcd = new PCF8566Full(c);
        assertArrayEquals(init(), c.writes().get(0));
        assertEquals(2, lcd.columnsPerByte());

        lcd.disable();
        assertArrayEquals(b(0x40), last(c));
        lcd.enable();
        assertArrayEquals(b(0x48), last(c));

        lcd.setMode(1, PCF8566Full.BIAS_1_2);
        assertArrayEquals(b(0x4D), last(c));
        assertEquals(8, lcd.columnsPerByte());
        lcd.clear();
        assertArrayEquals(zeros(0x00, 3), last(c));
        lcd.setMode(2);
        assertArrayEquals(b(0x4A), last(c));
        assertEquals(4, lcd.columnsPerByte());
        lcd.clear();
        assertArrayEquals(zeros(0x00, 6), last(c));
        lcd.setMode(3);
        assertArrayEquals(b(0x4B), last(c));
        assertEquals(3, lcd.columnsPerByte());
        lcd.clear();
        assertArrayEquals(zeros(0x00, 8), last(c));
        lcd.setMode(4, PCF8566Full.BIAS_1_3);
        assertArrayEquals(b(0x48), last(c));
        assertThrows(IllegalArgumentException.class, () -> lcd.setMode(5));
        assertThrows(IllegalArgumentException.class, () -> lcd.setMode(4, 2));
    }

    @Test
    void fullPowerBlinkBankDevice() throws Exception {
        MockConnection c = new MockConnection();
        PCF8566Full lcd = new PCF8566Full(c);

        lcd.setPowerSaving(true);
        assertArrayEquals(b(0x58), last(c));
        lcd.setMode(2, PCF8566Full.BIAS_1_2);
        assertArrayEquals(b(0x5E), last(c));
        lcd.disable();
        assertArrayEquals(b(0x56), last(c));
        lcd.enable();
        lcd.setPowerSaving(false);
        assertArrayEquals(b(0x4E), last(c));

        lcd.setBlink(PCF8566Full.BLINK_1_HZ);
        assertArrayEquals(b(0x72), last(c));
        lcd.setBlink(PCF8566Full.BLINK_0_5_HZ, true);
        assertArrayEquals(b(0x77), last(c));
        assertThrows(IllegalArgumentException.class, () -> lcd.setBlink(4));

        lcd.setBank(1, 0);
        assertArrayEquals(b(0x7A), last(c));
        lcd.setBank(0, 1);
        assertArrayEquals(b(0x79), last(c));
        assertThrows(IllegalArgumentException.class, () -> lcd.setBank(2, 0));

        lcd.deviceSelect(5);
        assertArrayEquals(b(0x65), last(c));
        assertThrows(IllegalArgumentException.class, () -> lcd.deviceSelect(8));
    }
}
