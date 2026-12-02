///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-java:1.6.1

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.display.PCF2116Full;

public class Demo {
    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.decode(System.getenv().getOrDefault("I2C_ADDR", "0x3A"));
        try (var connection = new I2CConnection(bus, addr)) {   // open I²C bus, (bus, address=0x3A) → I2CConnection
            var lcd = new PCF2116Full(connection);   // construct driver, (connection, layout=LAYOUT_2X24, generator=false) → PCF2116Full
            lcd.configure(PCF2116Full.LAYOUT_2X24, false);   // function set, (layout, generator) → void

            // --- Define the degree sign and a heart ---
            // Two user characters in CGRAM; they are written to the display as codes 0 and 1.
            int[] degree = {0x06, 0x09, 0x09, 0x06, 0x00, 0x00, 0x00, 0x00};
            int[] heart  = {0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00};
            lcd.createChar(0, degree);   // define user character, (index 0..15, rows[8]) → void
            lcd.createChar(1, heart);   // define user character, (index 0..15, rows[8]) → void

            // --- Static title line ---
            lcd.clear();   // clear display, () → void
            lcd.printAt(0, 0, "Periph PCF2116 status");   // write text, (col, row, text) → void

            // --- Uptime counter once per second ---
            // Row 1 shows the counter, a temperature with the degree sign and a heart.
            for (int seconds = 0; seconds < 10; seconds++) {
                lcd.setCursor(0, 1);   // move cursor, (col, row) → void
                lcd.write(String.format("Up %3d s  21.5", seconds));   // write text at the cursor, (text) → void
                lcd.writeChar(0);   // write raw character code, (code) → void
                lcd.write("C ");   // write text at the cursor, (text) → void
                lcd.writeChar(1);   // write raw character code, (code) → void
                Thread.sleep(1000);
            }

            // --- Scroll the display ---
            // The whole display shifts; DDRAM lines are not consecutive so each line wraps on its own.
            for (int i = 0; i < 8; i++) {
                lcd.shiftDisplay(false);   // shift display, (right) → void
                Thread.sleep(200);
            }
            for (int i = 0; i < 8; i++) {
                lcd.shiftDisplay(true);   // shift display, (right) → void
                Thread.sleep(200);
            }
            lcd.home();   // return home, () → void

            // --- Cursor and blink ---
            lcd.setCursor(21, 0);   // move cursor, (col, row) → void
            lcd.cursor(true, false);   // cursor, (on, blink) → void
            Thread.sleep(1500);
            lcd.cursor(true, true);   // cursor, (on, blink) → void
            Thread.sleep(1500);
            lcd.cursor(false, false);   // cursor, (on, blink) → void

            lcd.clear();   // clear display, () → void
            lcd.display(false);   // display on/off, (on) → void
        }
    }
}
