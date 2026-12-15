///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-java:${periph.version:RELEASE}

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.display.PCF2119Minimal;
import it.uhde.periph.chips.display.PCF2119Full;

public class PCF2119Test {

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
                var lcd = new PCF2119Minimal(connection, 2119, "A", 5.0); // vlcd 5.0 V turns the internal generator on; 0 = external supply
                lcd.clear();
                lcd.printAt(0, 0, "PCF2119 test");
                lcd.setCursor(40, 5); // out of range, ignored
                lcd.write("café"); // non-ASCII becomes '?'
                lcd.writeChar(0x41);
                lcd.home();
                checkTrue("minimal", true);
            } catch (Exception e) {
                System.out.println("FAIL minimal: " + e);
                failed++;
            }

            PCF2119Full full = new PCF2119Full(connection, 2119, "A", 5.0);
            try {
                full.configure(PCF2119Full.LAYOUT_2_LINES);
                checkTrue("configure", full.rows() == 2 && full.columns() == 16);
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
                full.createChar(8, heart);
                full.createChar(9, heart);
                full.writeChars(new byte[]{8, 9});
                checkTrue("custom_chars", true);
            } catch (Exception e) {
                System.out.println("FAIL custom_chars: " + e);
                failed++;
            }

            try {
                full.setVlcd(5.0);
                full.setIconVlcd(5.0);
                full.setVoltageMultiplier(4);
                full.setTemperatureCoefficient(0);
                full.setOrientation(true, true);
                full.setOrientation(false, false);
                full.setScreen(false);
                checkTrue("voltage_orientation", true);
            } catch (Exception e) {
                System.out.println("FAIL voltage_orientation: " + e);
                failed++;
            }

            try {
                full.setIcon(0, true, false);
                full.setIcon(1, true, true);
                full.setIconMode(false, true, false);
                full.setIconMode(false, false, false);
                full.clearIcons();
                checkTrue("icons", true);
            } catch (Exception e) {
                System.out.println("FAIL icons: " + e);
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
