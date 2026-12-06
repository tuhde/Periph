///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.display.PCF8577CMinimal;
import it.uhde.periph.chips.display.PCF8577CFull;

public class PCF8577CTest {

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
        int addr = Integer.decode(System.getenv().getOrDefault("I2C_ADDR", "0x3A"));

        try (var connection = new I2CConnection(bus, addr)) {
            // The PCF8577C is write-only, so the tests check that every call completes without a
            // bus error (a NACK throws); the display is judged by eye.
            PCF8577CMinimal[] lcd = new PCF8577CMinimal[1];
            checkOk("init", () -> lcd[0] = new PCF8577CMinimal(connection));
            if (lcd[0] != null) {
                checkOk("write_segments", () -> lcd[0].writeSegments(0x0000FFFF));
                checkOk("set_segment", () -> { for (int s = 1; s <= 32; s++) lcd[0].setSegment(s, true); });
                checkOk("write_raw", () -> lcd[0].writeRaw(new byte[] {0x55, 0x2A, 0x55, 0x2A}));
                checkOk("clear", () -> lcd[0].clear());
            }

            PCF8577CFull[] full = new PCF8577CFull[1];
            checkOk("full_init", () -> full[0] = new PCF8577CFull(connection));
            if (full[0] != null) {
                PCF8577CFull f = full[0];
                checkOk("write_bank", () -> f.writeBank(1, 0x55555555));
                checkOk("show_bank", () -> { f.showBank(1); f.showBank(0); });
                checkOk("set_mode_duplex", () -> f.setMode(true));
                checkOk("write_duplex", () -> f.writeDuplex(0x0000FFFF, 0xFFFF0000));
                checkOk("set_segment_duplex", () -> f.setSegmentDuplex(1, 2, true));
                checkOk("set_mode_direct", () -> f.setMode(false));
                checkOk("set_subaddress", () -> f.setSubaddress(0));
                checkOk("write_raw_at", () -> f.writeRawAt(0, new byte[] {0x0F, 0x00, 0x70, 0x00}));
                checkOk("output_expander", () -> f.outputExpander(0x0000000F));
                checkOk("restore", () -> { f.writeDuplex(0, 0); f.clear(); });
            }
        }

        System.out.println("===DONE: " + passed + " passed, " + failed + " failed===");
        System.exit(failed == 0 ? 0 : 1);
    }
}
