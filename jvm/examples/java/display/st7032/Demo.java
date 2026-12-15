///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-java:${periph.version:RELEASE}

// Blank or solid display? Check contrast (setContrast) and the booster capacitors first; the ST7032 has no V0 trimmer.
import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.connection.I2CCharLcdConnection;
import it.uhde.periph.chips.display.St7032Full;

public class Demo {
    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.decode(System.getenv().getOrDefault("I2C_ADDR", "0x3E"));
        try (var connection = new I2CConnection(bus, addr)) {   // open I²C bus, (bus, address=0x3E) → I2CConnection
            var link = new I2CCharLcdConnection(connection);   // create I²C character LCD link, (connection) → I2CCharLcdConnection
            var lcd = new St7032Full(link, 2, 16, St7032Full.SUPPLY_3V3, -1);   // construct driver, (connection, lines=2, columns=16, supply=SUPPLY_3V3, contrast=-1) → St7032Full

            // --- Load the bar-graph characters ---
            // CGRAM characters 0..4 have 1..5 pixel columns filled from the left, so a progress bar
            // can grow one pixel column at a time.
            for (int index = 0; index < 5; index++) {
                int pattern = (0x1F << (4 - index)) & 0x1F;
                lcd.createChar(index, new int[]{pattern, pattern, pattern, pattern, pattern, pattern, pattern, pattern});   // define user character, (index 0..7, rows[8]) → void
            }

            // --- Title ---
            lcd.printAt(0, 0, "Periph ST7032");   // write text, (col, row, text) → void

            // --- Progress bar, ten updates per second ---
            // 16 cells of 5 columns give 80 steps.
            for (int step = 0; step <= 80; step++) {
                lcd.setCursor(0, 1);   // move cursor, (col, row) → void
                for (int i = 0; i < step / 5; i++) lcd.writeChar(4);   // write raw character code, (code) → void
                if (step % 5 != 0) lcd.writeChar(step % 5 - 1);   // write raw character code, (code) → void
                Thread.sleep(100);
            }

            // --- Contrast sweep ---
            for (int c = 24; c <= 56; c++) {
                lcd.setContrast(c);   // set contrast, (value 0..63) → void
                Thread.sleep(80);
            }
            lcd.setContrast(40);   // set contrast, (value 0..63) → void

            // --- Marquee: shift the whole display ---
            lcd.printAt(0, 1, "Shifted display ");   // write text, (col, row, text) → void
            for (int i = 0; i < 8; i++) {
                lcd.shiftDisplay(true);   // shift display, (right) → void
                Thread.sleep(250);
            }
            lcd.returnHome();   // return home, () → void

            // --- Double-height message ---
            lcd.clear();   // clear display, () → void
            lcd.setDoubleHeight(true);   // double height, (on) → void
            lcd.printAt(0, 0, "Periph ST7032");   // write text, (col, row, text) → void
            Thread.sleep(3000);
            lcd.setDoubleHeight(false);   // double height, (on) → void
            lcd.clear();   // clear display, () → void
        }
    }
}
