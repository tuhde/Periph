///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-java:${periph.version:RELEASE}

// Blank or solid display? Check contrast (setContrast) and the booster capacitors first; the ST7032 has no V0 trimmer.
import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.connection.I2CCharLcdConnection;
import it.uhde.periph.chips.display.St7032Full;

public class Complete {
    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.decode(System.getenv().getOrDefault("I2C_ADDR", "0x3E"));
        try (var connection = new I2CConnection(bus, addr)) {   // open I²C bus, (bus, address=0x3E) → I2CConnection
            var link = new I2CCharLcdConnection(connection);   // create I²C character LCD link, (connection) → I2CCharLcdConnection
            var lcd = new St7032Full(link, 2, 16, St7032Full.SUPPLY_3V3, -1);   // construct driver, (connection, lines=2, columns=16, supply=SUPPLY_3V3, contrast=-1) → St7032Full

            lcd.clear();   // clear display, () → void
            // spaces to all DDRAM, cursor to (0, 0) (2 ms)
            lcd.printAt(0, 0, "Complete example");   // write text, (col, row, text) → void
            // ASCII 0x20..0x7D, anything else becomes '?'
            lcd.setCursor(0, 1);   // move cursor, (col, row) → void
            // out-of-range positions are ignored
            lcd.write("Cursor + blink");   // write text at the cursor, (text) → void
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

            lcd.setContrast(16);   // set contrast, (value 0..63) → void
            // table 1: Power byte + Contrast low byte
            Thread.sleep(1000);
            lcd.setContrast(56);   // set contrast, (value 0..63) → void
            Thread.sleep(1000);
            lcd.setContrast(40);   // set contrast, (value 0..63) → void
            // 40 is the 3.3 V preset
            lcd.setBooster(true);   // voltage booster, (on) → void
            lcd.setFollower(true, 4);   // voltage follower, (on, ratio 0..7) → void
            // 1 + Rb/Ra = 2
            lcd.setBias(false);   // LCD bias, (quarter) → void
            // false = 1/5 bias
            lcd.setOscFrequency(4);   // internal oscillator, (value 0..7) → void
            // 4 = 183 Hz frame frequency (reset value)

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
            lcd.returnHome();   // return home, () → void

            lcd.setEntryMode(false, false);   // entry mode, (increment, shift) → void
            // the cursor now moves left after each character
            lcd.printAt(15, 1, "desrever");   // write text, (col, row, text) → void
            lcd.setEntryMode(true, false);   // entry mode, (increment, shift) → void
            Thread.sleep(2000);

            lcd.clear();   // clear display, () → void
            lcd.printAt(0, 0, "Double height");   // write text, (col, row, text) → void
            lcd.setDoubleHeight(true);   // double height, (on) → void
            // one line of 16 characters, only row 0 addressable
            Thread.sleep(2000);
            lcd.setDoubleHeight(false);   // double height, (on) → void

            lcd.icon(true);   // ICON display, (on) → void
            // the reference module has no icons
            lcd.writeIcon(0, 0x10);   // write ICON RAM, (address 0..15, value) → void
            lcd.icon(false);   // ICON display, (on) → void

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
        }
    }
}
