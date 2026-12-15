///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-java:${periph.version:RELEASE}

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.display.PCF2119Full;

public class Complete {
    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.decode(System.getenv().getOrDefault("I2C_ADDR", "0x3A"));
        try (var connection = new I2CConnection(bus, addr)) {   // open I²C bus, (bus, address=0x3A) → I2CConnection
            // vlcd = 5.0 V switches the internal LCD voltage generator on; use 0 with an external VLCD supply
            // (a module without external supply shows nothing while vlcd is 0).
            var lcd = new PCF2119Full(connection, 2119, "A", 5.0);   // construct driver, (connection, variant, charset, vlcd) → PCF2119Full

            lcd.configure(PCF2119Full.LAYOUT_2_LINES);   // function set, (layout) → void
            // layouts: LAYOUT_2_LINES, LAYOUT_1_LINE, LAYOUT_1_LINE_MUX9
            System.out.println(lcd.rows() + " x " + lcd.columns());   // current layout, () → int, () → int
            lcd.setVlcd(5.0);   // character-mode LCD voltage, (volts) → void — 2.2 .. 6.5 V, 0 = generator off
            lcd.setIconVlcd(5.0);   // icon-mode LCD voltage, (volts) → void
            lcd.setVoltageMultiplier(4);   // HV generator stages, (stages 2..4) → void
            lcd.setTemperatureCoefficient(0);   // temperature coefficient, (level 0..3) → void
            lcd.clear();   // clear display, () → void
            lcd.printAt(0, 0, "Complete example");   // write text, (col, row, text) → void
            lcd.setCursor(0, 1);   // move cursor, (col, row) → void
            lcd.write("Cursor + blink");   // write text at the cursor, (text) → void
            lcd.cursor(true, true);   // cursor, (on, blink) → void
            Thread.sleep(2000);
            lcd.cursor(false, false);   // cursor, (on, blink) → void

            int[] heart = {0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00};
            int[] arrow = {0x04, 0x02, 0x1F, 0x02, 0x04, 0x00, 0x00, 0x00};
            lcd.createChar(8, heart);   // define user character, (index 0..15, rows[8]) → void
            lcd.createChar(9, arrow);   // define user character, (index 0..15, rows[8]) → void
            lcd.clear();   // clear display, () → void
            lcd.setCursor(0, 0);   // move cursor, (col, row) → void
            lcd.write("I ");   // write text at the cursor, (text) → void
            lcd.writeChar(8);   // write raw character code, (code) → void
            lcd.writeChars(new byte[]{0x20, 0x41, 0x42, 0x43, 0x20, 9});   // write raw character codes, (codes) → void
            Thread.sleep(2000);

            lcd.clear();   // clear display, () → void
            lcd.setEntryMode(true, false);   // entry mode, (increment, shift) → void
            lcd.printAt(0, 0, "Shift display ->");   // write text, (col, row, text) → void
            lcd.printAt(0, 1, "0123456789ABCDEF");   // write text, (col, row, text) → void
            Thread.sleep(1000);
            for (int i = 0; i < 6; i++) {
                lcd.shiftDisplay(true);   // shift display, (right) → void
                Thread.sleep(300);
            }
            lcd.home();   // return home, () → void — undoes the display shift
            lcd.shiftCursor(true);   // shift cursor, (right) → void
            Thread.sleep(1000);

            lcd.setIcon(0, true, false);   // icon on/off, (index 0..159, on, blink) → void
            lcd.setIcon(1, true, true);   // icon on/off, (index 0..159, on, blink) → void
            lcd.setIconMode(false, true, false);   // icon control, (iconsOnly, blink, direct) → void — direct must NOT be used with an external VLCD supply
            Thread.sleep(1500);
            lcd.clearIcons();   // all icons off, () → void
            lcd.setOrientation(true, true);   // mirror columns / rows, (mirrorColumns, mirrorRows) → void
            Thread.sleep(1000);
            lcd.setOrientation(false, false);   // mirror columns / rows, (mirrorColumns, mirrorRows) → void
            lcd.setScreen(false);   // split-screen column connection, (mirrored) → void

            lcd.display(false);   // display on/off, (on) → void
            Thread.sleep(800);
            lcd.display(true);   // display on/off, (on) → void
            lcd.resetByInstruction();   // re-run the initialisation sequence, () → void
            var status = lcd.readBusy();   // busy flag and address counter, () → BusyStatus — needs a connection that can read
            System.out.println(status.busy() + " " + status.address());
        }
    }
}
