///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-kotlin:1.7.0
// SSD1327 minimal example: 1.5" 128 x 128 16-gray OLED module (SSD1327) over I2C on a Raspberry Pi (JVM).
// Wiring: SDA=GPIO2, SCL=GPIO3 (/dev/i2c-1), VCC = 3V3, panel supply VCC (8-18 V) on the module; address 0x3C (SA0 = VSS) or 0x3D (SA0 = VCI). For 4-wire SPI use SSD1327SpiFull with a display connection (no BUSY). Minimal use: a gray ramp, a border and a diagonal.

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.display.SSD1327Minimal

fun main() {
    val bus  = System.getenv("I2C_BUS")?.toInt()  ?: 1
    val addr = System.getenv("I2C_ADDR")?.let { Integer.decode(it) } ?: 0x3C
    I2CConnection(bus, addr).use { conn ->                                // open I2C connection, (bus, address=0x3C) → I2CConnection
        val lcd = SSD1327Minimal(conn)                                        // construct driver, (connection, width=128, height=128, remap=0x00) → SSD1327Minimal

        lcd.clear(0)                                                          // clear framebuffer, (gray 0..15) → void
        for (x in 0 until 128) {
            for (y in 8 until 24) {
                lcd.setPixel(x, y, x shr 3)                                   // set pixel, (x 0..127, y 0..127, gray 0..15) → void
            }
            lcd.setPixel(x, 0, 15)                                            // set pixel, (x 0..127, y 0..127, gray 0..15) → void
            lcd.setPixel(x, 127, 15)                                          // set pixel, (x 0..127, y 0..127, gray 0..15) → void
            lcd.setPixel(x, x, 10)                                            // set pixel, (x 0..127, y 0..127, gray 0..15) → void
        }
        for (y in 0 until 128) {
            lcd.setPixel(0, y, 15)                                            // set pixel, (x 0..127, y 0..127, gray 0..15) → void
            lcd.setPixel(127, y, 15)                                          // set pixel, (x 0..127, y 0..127, gray 0..15) → void
        }
        lcd.show()                                                            // send framebuffer to the display, () → void
    }
}
