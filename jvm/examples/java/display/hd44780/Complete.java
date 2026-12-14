///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-java:${periph.version:RELEASE}

// Blank display or solid blocks only? Turn the module's contrast trimmer (V0) first.
import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.connection.PCF8574CharLcdConnection;
import it.uhde.periph.chips.display.Hd44780Full;

public class Complete {
    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.decode(System.getenv().getOrDefault("I2C_ADDR", "0x27"));
        try (var connection = new I2CConnection(bus, addr)) {   // open I²C bus, (bus, address=0x27) → I2CConnection
            // Other links:
            //   new I2CCharLcdConnection(connection)                        AiP31068 0x3E / RW1063 0x3C..0x3F
            //   new ParallelCharLcdConnection(rs, e, d4, d5, d6, d7, bl)    4-bit GPIO, R/W tied to GND
            var link = new PCF8574CharLcdConnection(connection);   // create backpack link, (connection) → PCF8574CharLcdConnection
            var lcd = new Hd44780Full(link, 16, 2, "A00", false);   // construct driver, (connection, columns, rows, rom, tallFont) → Hd44780Full

            lcd.clear();   // clear display, () → void
            // spaces to all DDRAM, cursor to (0, 0) (5 ms)
            lcd.printAt(0, 0, "Complete example");   // write text, (col, row, text) → void
            // mapped to the ROM variant, one cell per code point
            lcd.setCursor(0, 1);   // move cursor, (col, row) → void
            // out-of-range positions are ignored
            lcd.write("21°C 4.7µF");   // write text at the cursor, (text) → void
            // degree and micro signs exist in the A00 ROM
            lcd.writeChar(0xF4);   // write raw character code, (code) → void
            // 0xF4 is the ohm sign in A00
            Thread.sleep(2000);

            lcd.cursor(true, true);   // cursor, (on, blink) → void
            // underline cursor plus blinking block
            Thread.sleep(2000);
            lcd.cursor(false, false);   // cursor, (on, blink) → void

            int[] heart = {0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00};
            lcd.createChar(0, heart);   // define user character, (index 0..7, rows[8]) → void
            // 8 rows of 5 bits into CGRAM, DDRAM address restored
            lcd.clear();   // clear display, () → void
            lcd.write("I ");   // write text at the cursor, (text) → void
            lcd.writeChar(0);   // write raw character code, (code) → void
            // codes 0..7 show the CGRAM characters
            Thread.sleep(2000);

            lcd.home();   // return home, () → void
            // address 0 and display shift undone, DDRAM kept
            lcd.shiftCursor(true);   // move cursor, (right) → void
            // one cell without writing
            lcd.setDdramAddress(16);   // raw DDRAM address, (address 0x00..0x7F) → void
            // first cell right of the visible window
            lcd.write("hidden text");   // write text at the cursor, (text) → void
            for (int i = 0; i < 16; i++) {
                lcd.shiftDisplay(false);   // shift display, (right) → void
                // scrolls every row, DDRAM unchanged
                Thread.sleep(200);
            }
            lcd.home();   // return home, () → void

            lcd.setEntryMode(false, false);   // entry mode, (increment, shift) → void
            // the cursor now moves left after each character
            lcd.printAt(15, 1, "desrever");   // write text, (col, row, text) → void
            lcd.setEntryMode(true, false);   // entry mode, (increment, shift) → void
            Thread.sleep(2000);

            lcd.sendCommand(0x0C);   // raw instruction, (value) → void
            // display on, cursor off; bypasses address tracking
            lcd.setCursor(0, 0);   // move cursor, (col, row) → void
            lcd.sendData(0x2A);   // raw data byte, (value) → void
            // writes '*' at the cursor
            Thread.sleep(1000);

            lcd.display(false);   // display on/off, (on) → void
            // DDRAM content is kept
            Thread.sleep(800);
            lcd.display(true);   // display on/off, (on) → void
            lcd.backlight(false);   // backlight, (on) → void
            Thread.sleep(800);
            lcd.backlight(true);   // backlight, (on) → void
        }
    }
}
