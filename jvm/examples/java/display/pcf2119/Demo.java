///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-java:${periph.version:RELEASE}

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.display.PCF2119Full;

public class Demo {
    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.decode(System.getenv().getOrDefault("I2C_ADDR", "0x3A"));
        try (var connection = new I2CConnection(bus, addr)) {   // open I²C bus, (bus, address=0x3A) → I2CConnection
            // vlcd = 5.0 V switches the internal LCD voltage generator on; use 0 with an external VLCD supply
            // (a module without external supply shows nothing while vlcd is 0).
            var lcd = new PCF2119Full(connection, 2119, "A", 5.0);   // construct driver, (connection, variant, charset, vlcd) → PCF2119Full
            lcd.configure(PCF2119Full.LAYOUT_2_LINES);   // function set, (layout) → void

            // --- Define the degree sign and a heart ---
            // Two user characters in CGRAM (codes 8 and 9; codes 0..7 share the icon patterns).
            int[] degree = {0x06, 0x09, 0x09, 0x06, 0x00, 0x00, 0x00, 0x00};
            int[] heart = {0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00};
            lcd.createChar(8, degree);   // define user character, (index 0..15, rows[8]) → void
            lcd.createChar(9, heart);   // define user character, (index 0..15, rows[8]) → void

            // --- Static title line ---
            lcd.clear();   // clear display, () → void
            lcd.printAt(0, 0, "Periph PCF2119");   // write text, (col, row, text) → void

            // --- Uptime counter once per second ---
            // Row 1 shows the counter, a temperature with the degree sign and a heart.
            for (int seconds = 0; seconds < 10; seconds++) {
                lcd.setCursor(0, 1);   // move cursor, (col, row) → void
                lcd.write(String.format("Up %3d s 21.5", seconds));   // write text at the cursor, (text) → void
                lcd.writeChar(8);   // write raw character code, (code) → void
                lcd.write("C");   // write text at the cursor, (text) → void
                lcd.writeChar(9);   // write raw character code, (code) → void
                Thread.sleep(1000);
            }

            // --- Light the first 10 icons one by one ---
            // A module without icon segments shows nothing for the icon steps.
            for (int i = 0; i < 10; i++) {
                lcd.setIcon(i, true, false);   // icon on/off, (index 0..159, on, blink) → void
                Thread.sleep(200);
            }

            // --- Let one icon blink ---
            lcd.setIcon(3, true, true);   // icon on/off, (index 0..159, on, blink) → void
            lcd.setIconMode(false, true, false);   // icon control, (iconsOnly, blink, direct) → void
            Thread.sleep(3000);
            lcd.setIconMode(false, false, false);   // icon control, (iconsOnly, blink, direct) → void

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

            // --- Rotate by 180 degrees and back ---
            lcd.setOrientation(true, true);   // mirror columns / rows, (mirrorColumns, mirrorRows) → void
            Thread.sleep(2000);
            lcd.setOrientation(false, false);   // mirror columns / rows, (mirrorColumns, mirrorRows) → void

            lcd.clearIcons();   // all icons off, () → void
            lcd.clear();   // clear display, () → void
            lcd.display(false);   // display on/off, (on) → void
        }
    }
}
