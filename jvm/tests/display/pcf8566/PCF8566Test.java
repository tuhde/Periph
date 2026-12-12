///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.display.PCF8566Minimal;
import it.uhde.periph.chips.display.PCF8566Full;

public class PCF8566Test {

    static int passed = 0;
    static int failed = 0;

    static void checkTrue(String label, boolean condition) {
        if (condition) { System.out.println("PASS " + label); passed++; }
        else           { System.out.println("FAIL " + label); failed++; }
    }

    interface Step { void run() throws Exception; }

    static void checkOk(String label, Step step) {
        try { step.run(); checkTrue(label, true); }
        catch (Exception e) { System.out.println("FAIL " + label + ": " + e); failed++; }
    }

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.decode(System.getenv().getOrDefault("I2C_ADDR", "0x3E"));

        try (var connection = new I2CConnection(bus, addr)) {
            // The PCF8566 is write-only, so the tests check that every call completes without a
            // bus error (a NACK throws); the display is judged by eye.
            PCF8566Minimal[] lcd = new PCF8566Minimal[1];
            checkOk("init", () -> lcd[0] = new PCF8566Minimal(connection));
            if (lcd[0] != null) {
                checkOk("set_digit_7seg", () -> {
                    for (int p = 0; p < 12; p++) lcd[0].setDigit7seg(p, PCF8566Minimal.SEVEN_SEG[p % 10]);
                });
                checkOk("write_raw", () -> {
                    byte[] all = new byte[12];
                    java.util.Arrays.fill(all, (byte) (PCF8566Minimal.SEVEN_SEG[8] | PCF8566Minimal.SEG_DP));
                    lcd[0].writeRaw(0, all);
                });
                checkOk("clear", () -> lcd[0].clear());
            }

            PCF8566Full[] full = new PCF8566Full[1];
            checkOk("full_init", () -> full[0] = new PCF8566Full(connection));
            if (full[0] != null) {
                PCF8566Full f = full[0];
                checkTrue("columns_per_byte_default", f.columnsPerByte() == 2);
                checkOk("disable_enable", () -> { f.disable(); f.enable(); });
                checkOk("set_blink", () -> { f.setBlink(PCF8566Full.BLINK_2_HZ); f.setBlink(PCF8566Full.BLINK_OFF); });
                checkOk("set_power_saving", () -> { f.setPowerSaving(true); f.setPowerSaving(false); });
                checkOk("set_mode_static", () -> f.setMode(1, PCF8566Full.BIAS_1_2));
                checkTrue("columns_per_byte_static", f.columnsPerByte() == 8);
                checkOk("set_bank", () -> { f.setBank(1, 1); f.setBank(0, 0); });
                checkOk("set_blink_alternate", () -> { f.setBlink(PCF8566Full.BLINK_1_HZ, true); f.setBlink(PCF8566Full.BLINK_OFF); });
                checkOk("device_select", () -> f.deviceSelect(0));
                checkOk("restore_1_4", () -> { f.setMode(4, PCF8566Full.BIAS_1_3); f.clear(); });
            }
        }

        System.out.println("===DONE: " + passed + " passed, " + failed + " failed===");
        System.exit(failed == 0 ? 0 : 1);
    }
}
