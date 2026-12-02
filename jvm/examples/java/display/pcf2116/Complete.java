///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-java:1.6.1

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.display.PCF2116Full;

public class Complete {
    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.decode(System.getenv().getOrDefault("I2C_ADDR", "0x3A"));
        try (var connection = new I2CConnection(bus, addr)) {   // open I²C bus, (bus, address=0x3A) → I2CConnection
            var lcd = new PCF2116Full(connection);   // construct driver, (connection, layout=LAYOUT_2X24, generator=false) → PCF2116Full

            lcd.configure(PCF2116Full.LAYOUT_2X24, false);   // function set, (layout, generator) → void
            // layouts: LAYOUT_1X24, LAYOUT_2X12, LAYOUT_2X24, LAYOUT_4X12
            System.out.println(lcd.lines() + " x " + lcd.columns());   // current layout, () → int, () → int
            lcd.clear();   // clear display, () → void
            // fills DDRAM with spaces, cursor to home (2 ms)
            lcd.printAt(0, 0, "Complete example");   // write text, (col, row, text) → void
            lcd.setCursor(0, 1);   // move cursor, (col, row) → void
            lcd.write("Cursor + blink");   // write text at the cursor, (text) → void
            lcd.cursor(true, true);   // cursor, (on, blink) → void
            Thread.sleep(2000);
            lcd.cursor(false, false);   // cursor, (on, blink) → void

            int[] heart = {0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00};
            int[] arrow = {0x04, 0x02, 0x1F, 0x02, 0x04, 0x00, 0x00, 0x00};
            lcd.createChar(0, heart);   // define user character, (index 0..15, rows[8]) → void
            // 8 rows of 5 bits into CGRAM, address counter back to DDRAM 0
            lcd.createChar(9, arrow);   // define user character, (index 0..15, rows[8]) → void
            lcd.clear();   // clear display, () → void
            lcd.setCursor(0, 0);   // move cursor, (col, row) → void
            lcd.write("I ");   // write text at the cursor, (text) → void
            lcd.writeChar(0);   // write raw character code, (code) → void
            lcd.writeChars(new byte[]{0x20, 0x41, 0x42, 0x43, 0x20, 9});   // write raw character codes, (codes) → void
            Thread.sleep(2000);

            lcd.clear();   // clear display, () → void
            lcd.setEntryMode(true, false);   // entry mode, (increment, shift) → void
            lcd.printAt(0, 0, "Shift display ->");   // write text, (col, row, text) → void
            lcd.printAt(0, 1, "0123456789ABCDEFGHIJKLMN");   // write text, (col, row, text) → void
            Thread.sleep(1000);
            for (int i = 0; i < 6; i++) {
                lcd.shiftDisplay(true);   // shift display, (right) → void
                Thread.sleep(300);
            }
            lcd.home();   // return home, () → void — undoes the display shift
            lcd.shiftCursor(true);   // shift cursor, (right) → void
            Thread.sleep(1000);

            lcd.display(false);   // display on/off, (on) → void
            Thread.sleep(800);
            lcd.display(true);   // display on/off, (on) → void
            lcd.resetByInstruction();   // initialisation by instruction, () → void — datasheet Table 9
            var status = lcd.readBusy();   // busy flag and address counter, () → BusyStatus — needs a connection that can read
            System.out.println(status.busy() + " " + status.address());
        }
    }
}
