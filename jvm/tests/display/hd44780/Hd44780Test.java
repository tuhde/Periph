///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-java:${periph.version:RELEASE}

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.connection.PCF8574CharLcdConnection;
import it.uhde.periph.chips.display.Hd44780Full;

public class Hd44780Test {

    static int passed = 0;
    static int failed = 0;

    interface Check {
        void run() throws Exception;
    }

    // The driver is write-only, so the tests check that every call completes without a bus
    // error (a NACK throws); the display is judged by eye.
    static void check(String label, Check check) {
        try {
            check.run();
            System.out.println("PASS " + label);
            passed++;
        } catch (Exception e) {
            System.out.println("FAIL " + label + ": " + e);
            failed++;
        }
    }

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.decode(System.getenv().getOrDefault("I2C_ADDR", "0x27"));

        try (var connection = new I2CConnection(bus, addr)) {
            var lcd = new Hd44780Full(new PCF8574CharLcdConnection(connection));
            int[] heart = {0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00};
            check("text", () -> {
                lcd.clear();
                lcd.printAt(0, 0, "HD44780 test");
                lcd.setCursor(30, 5); // out of range, ignored
                lcd.write("21°C");
                lcd.writeChar(0x41);
                lcd.home();
            });
            check("display_control", () -> {
                lcd.display(true);
                lcd.cursor(true, true);
                lcd.cursor(false, false);
                lcd.setEntryMode(true, false);
                lcd.shiftDisplay(true);
                lcd.shiftDisplay(false);
                lcd.shiftCursor(true);
                lcd.shiftCursor(false);
                lcd.setDdramAddress(0x10);
                lcd.home();
            });
            check("custom_char_and_raw", () -> {
                lcd.createChar(0, heart);
                lcd.setCursor(0, 1);
                lcd.writeChar(0);
                lcd.backlight(false);
                lcd.backlight(true);
                lcd.sendCommand(0x0C);
                lcd.sendData(0x2A);
            });
            check("create_char_invalid_index", () -> {
                try {
                    lcd.createChar(8, heart);
                } catch (IllegalArgumentException expected) {
                    return;
                }
                throw new AssertionError("index 8 accepted");
            });
        }
        System.out.println("===DONE: " + passed + " passed, " + failed + " failed===");
        System.exit(failed == 0 ? 0 : 1);
    }
}
