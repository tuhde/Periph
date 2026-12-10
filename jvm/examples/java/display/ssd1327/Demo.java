///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2
// SSD1327 demo example: 1.5" 128 x 128 16-gray OLED module (SSD1327) over I2C on a Raspberry Pi (JVM).
// Wiring: SDA=GPIO2, SCL=GPIO3 (/dev/i2c-1), VCC = 3V3, panel supply VCC (8-18 V) on the module; address 0x3C (SA0 = VSS) or 0x3D (SA0 = VCI). For 4-wire SPI use SSD1327SpiFull with a display connection (no BUSY). Demo: 16 gray bars with a border and diagonal, a contrast fade, inverse flashes, a gamma gray table, hardware scroll and sleep.

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.display.SSD1327Full;

public class Demo {
    static void drawRamp(SSD1327Full lcd) throws Exception {
        lcd.clear(0);                                                         // clear framebuffer, (gray 0..15) → void
        for (int g = 0; g < 16; g++) {
            lcd.drawRect(g * 8, 0, 8, 128, g, true);                          // draw filled rectangle, (x, y, w, h, gray, fill) → void
        }
        lcd.drawRect(0, 0, 128, 128, 15, false);                              // draw rectangle outline, (x, y, w, h, gray, fill) → void
        lcd.drawLine(0, 0, 127, 127, 8);                                      // draw line, (x0, y0, x1, y1, gray) → void
        lcd.show();                                                           // send framebuffer to the display, () → void
    }

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.decode(System.getenv().getOrDefault("I2C_ADDR", "0x3C"));
        try (var conn = new I2CConnection(bus, addr)) {                   // open I2C connection, (bus, address=0x3C) → I2CConnection
            var lcd = new SSD1327Full(conn);                                      // construct driver, (connection, width=128, height=128, remap=0x00) → SSD1327Full

            // --- 16 vertical gray bars ---
            // Bar g has gray level g, so the ramp shows the whole linear gray-scale table.
            drawRamp(lcd);

            // --- Fade the contrast down and back up ---
            for (int v = 255; v >= 0; v -= 5) {
                lcd.setContrast(v);                                           // set contrast, (value 0..255) → void
                Thread.sleep(20);
            }
            for (int v = 0; v <= 255; v += 5) {
                lcd.setContrast(v);
                Thread.sleep(20);
            }

            // --- Flash the inverse display twice ---
            for (int i = 0; i < 2; i++) {
                lcd.setInvert(true);                                          // invert display, (on) → void
                Thread.sleep(400);
                lcd.setInvert(false);                                         // invert display, (on) → void
                Thread.sleep(400);
            }

            // --- Gamma-corrected gray table ---
            // Squared pulse widths make the dark bars darker; the framebuffer is redrawn unchanged.
            int[] gamma = new int[15];
            for (int i = 0; i < 15; i++) gamma[i] = 1 + (i + 1) * (i + 1) * 27 / 196 + (i + 1);
            lcd.setGrayTable(gamma);                                          // gray table, (15 strictly increasing widths 1..63, or null) → void
            drawRamp(lcd);
            Thread.sleep(2000);
            lcd.setGrayTable(null);                                           // gray table, (null = linear) → void
            drawRamp(lcd);

            // --- Hardware horizontal scroll for five seconds ---
            lcd.setScrollHorizontal(true, 0, 127, 0, 0, 63);                  // scroll setup, (right, startRow, endRow, interval 0..7, startCol, endCol) → void
            lcd.scrollStart();                                                // start scrolling, () → void
            Thread.sleep(5000);
            lcd.scrollStop();                                                 // stop scrolling and rewrite the RAM, () → void

            // --- Power down ---
            // Deep sleep switches the display and the internal VDD regulator off; the RAM is kept.
            lcd.sleep(true);                                                  // enter sleep, (deep) → void
        }
    }
}
