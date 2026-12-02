///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-java:1.6.1

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.display.PCF2116Minimal;
import it.uhde.periph.chips.display.PCF2116Full;

public class PCF2116Test {

    static int passed = 0;
    static int failed = 0;

    static void checkTrue(String label, boolean condition) {
        if (condition) { System.out.println("PASS " + label); passed++; }
        else           { System.out.println("FAIL " + label); failed++; }
    }

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.decode(System.getenv().getOrDefault("I2C_ADDR", "0x3A"));

        try (var connection = new I2CConnection(bus, addr)) {

            // The chip has no ID register and the drivers are write-only, so the tests check that
            // every call completes without a bus error (a NACK throws); the display is judged by eye.
            try {
                var lcd = new PCF2116Minimal(connection);
                lcd.clear();
                lcd.printAt(0, 0, "PCF2116 test");
                lcd.setCursor(30, 5); // out of range, ignored
                lcd.write("café"); // non-ASCII becomes '?'
                lcd.writeChar(0x41);
                lcd.home();
                checkTrue("minimal", true);
            } catch (Exception e) {
                System.out.println("FAIL minimal: " + e);
                failed++;
            }

            PCF2116Full full = new PCF2116Full(connection);
            try {
                full.configure(PCF2116Full.LAYOUT_2X24, false);
                checkTrue("configure", full.lines() == 2 && full.columns() == 24);
            } catch (Exception e) {
                System.out.println("FAIL configure: " + e);
                failed++;
            }

            try {
                full.display(true);
                full.cursor(true, true);
                full.cursor(false, false);
                full.setEntryMode(true, false);
                full.shiftDisplay(true);
                full.shiftDisplay(false);
                full.shiftCursor(true);
                full.shiftCursor(false);
                full.home();
                checkTrue("display_control", true);
            } catch (Exception e) {
                System.out.println("FAIL display_control: " + e);
                failed++;
            }

            try {
                int[] heart = {0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00};
                full.createChar(0, heart);
                full.createChar(9, heart);
                full.writeChars(new byte[]{0, 1, 9});
                checkTrue("custom_chars", true);
            } catch (Exception e) {
                System.out.println("FAIL custom_chars: " + e);
                failed++;
            }

            try {
                full.resetByInstruction();
                checkTrue("reset_by_instruction", true);
            } catch (Exception e) {
                System.out.println("FAIL reset_by_instruction: " + e);
                failed++;
            }
        }

        System.out.println("===DONE: " + passed + " passed, " + failed + " failed===");
        System.exit(failed == 0 ? 0 : 1);
    }
}
