///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-java:${periph.version:RELEASE}

// Blank display or solid blocks only? Turn the module's contrast trimmer (V0) first.
import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.connection.PCF8574CharLcdConnection;
import it.uhde.periph.chips.display.Hd44780Full;

public class Demo {
    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.decode(System.getenv().getOrDefault("I2C_ADDR", "0x27"));
        try (var connection = new I2CConnection(bus, addr)) {   // open I²C bus, (bus, address=0x27) → I2CConnection
            // Two-row status display on a 16 x 2 module behind a PCF8574 backpack. Instead of the backpack:
            //   new I2CCharLcdConnection(connection)                        AiP31068 0x3E / RW1063 0x3C..0x3F
            //   new ParallelCharLcdConnection(rs, e, d4, d5, d6, d7, bl)    4-bit GPIO, R/W tied to GND
            var link = new PCF8574CharLcdConnection(connection);   // create backpack link, (connection) → PCF8574CharLcdConnection
            var lcd = new Hd44780Full(link, 16, 2, "A00", false);   // construct driver, (connection, columns, rows, rom, tallFont) → Hd44780Full

            // --- Load the bar-graph characters ---
            // CGRAM characters 0..4 have 1..5 pixel columns filled from the left, so a progress bar
            // can grow one pixel column at a time.
            for (int index = 0; index < 5; index++) {
                int pattern = (0x1F << (4 - index)) & 0x1F;
                lcd.createChar(index, new int[]{pattern, pattern, pattern, pattern, pattern, pattern, pattern, pattern});   // define user character, (index 0..7, rows[8]) → void
            }

            // --- Title ---
            // The degree, ohm and micro signs prove that the ROM variant matches the module.
            lcd.printAt(0, 0, "Status 25°C Ω µ");   // write text, (col, row, text) → void

            // --- Progress bar, ten updates per second ---
            // 16 cells of 5 columns give 80 steps.
            for (int step = 0; step <= 80; step++) {
                lcd.setCursor(0, 1);   // move cursor, (col, row) → void
                for (int i = 0; i < step / 5; i++) {
                    lcd.writeChar(4);   // write raw character code, (code) → void
                }
                if (step % 5 != 0) {
                    lcd.writeChar(step % 5 - 1);   // write raw character code, (code) → void
                }
                Thread.sleep(100);
            }

            // --- Scroll the title away and switch the backlight off ---
            for (int i = 0; i < 16; i++) {
                lcd.shiftDisplay(false);   // shift display, (right) → void
                Thread.sleep(200);
            }
            lcd.clear();   // clear display, () → void
            lcd.backlight(false);   // backlight, (on) → void
        }
    }
}
