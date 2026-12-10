///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2
// SH1107 minimal example: 1.5" 128 x 128 OLED module (SH1107) over I2C on a Raspberry Pi (JVM).
// Wiring: SDA=GPIO2, SCL=GPIO3 (/dev/i2c-1), VCC = 3V3; address 0x3C (SA0 = VSS) or 0x3D (SA0 = VDD1). Minimal use: a border and a diagonal on the 128 x 128 panel.

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.display.SH1107Minimal

fun main() {
    val bus  = System.getenv("I2C_BUS")?.toInt()  ?: 1
    val addr = System.getenv("I2C_ADDR")?.let { Integer.decode(it) } ?: 0x3C
    I2CConnection(bus, addr).use { conn ->                                    // open I2C connection, (bus, address=0x3C) → I2CConnection
        val lcd = SH1107Minimal(conn)                                         // construct driver, (connection, width=128, height=128, internalDcdc=true) → SH1107Minimal

        lcd.clear()                                                           // clear framebuffer, () → void
        for (x in 0 until 128) {
            lcd.setPixel(x, 0, true)                                          // set pixel, (x 0..127, y 0..127, on) → void
            lcd.setPixel(x, 127, true)                                        // set pixel, (x 0..127, y 0..127, on) → void
            lcd.setPixel(x, x / 2, true)                                      // set pixel, (x 0..127, y 0..127, on) → void
        }
        for (y in 0 until 128) {
            lcd.setPixel(0, y, true)                                          // set pixel, (x 0..127, y 0..127, on) → void
            lcd.setPixel(127, y, true)                                        // set pixel, (x 0..127, y 0..127, on) → void
        }
        lcd.show()                                                            // send framebuffer to the display, () → void
    }
}
