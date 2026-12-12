///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0
// SSD1327 minimal example: 1.5" 128 x 128 16-gray OLED module (SSD1327) over I2C on a Raspberry Pi (JVM).
// Wiring: SDA=GPIO2, SCL=GPIO3 (/dev/i2c-1), VCC = 3V3, panel supply VCC (8-18 V) on the module; address 0x3C (SA0 = VSS) or 0x3D (SA0 = VCI). For 4-wire SPI use SSD1327SpiFull with a display connection (no BUSY). Minimal use: a gray ramp, a border and a diagonal.

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.display.SSD1327Minimal;

public class Minimal {
    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.decode(System.getenv().getOrDefault("I2C_ADDR", "0x3C"));
        try (var conn = new I2CConnection(bus, addr)) {                   // open I2C connection, (bus, address=0x3C) → I2CConnection
            var lcd = new SSD1327Minimal(conn);                                   // construct driver, (connection, width=128, height=128, remap=0x00) → SSD1327Minimal

            lcd.clear(0);                                                     // clear framebuffer, (gray 0..15) → void
            for (int x = 0; x < 128; x++) {
                for (int y = 8; y < 24; y++) {
                    lcd.setPixel(x, y, x >> 3);                               // set pixel, (x 0..127, y 0..127, gray 0..15) → void
                }
                lcd.setPixel(x, 0, 15);                                       // set pixel, (x 0..127, y 0..127, gray 0..15) → void
                lcd.setPixel(x, 127, 15);                                     // set pixel, (x 0..127, y 0..127, gray 0..15) → void
                lcd.setPixel(x, x, 10);                                       // set pixel, (x 0..127, y 0..127, gray 0..15) → void
            }
            for (int y = 0; y < 128; y++) {
                lcd.setPixel(0, y, 15);                                       // set pixel, (x 0..127, y 0..127, gray 0..15) → void
                lcd.setPixel(127, y, 15);                                     // set pixel, (x 0..127, y 0..127, gray 0..15) → void
            }
            lcd.show();                                                       // send framebuffer to the display, () → void
        }
    }
}
