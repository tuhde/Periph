///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-kotlin:${periph.version:RELEASE}

import it.uhde.periph.connection.DisplayConnection
import it.uhde.periph.connection.SysfsOutputPin
import it.uhde.periph.connection.WireMode
import it.uhde.periph.chips.display.UC1701Minimal

// UC1701 minimal example: 102 x 64 monochrome LCD (EA DOGS102) on a Raspberry Pi.
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCK=GPIO11, CS0=GPIO8 (CE0), CD=GPIO25, RST=GPIO17.
// Minimal use: a border and a diagonal on the 102 x 64 panel.

fun main() {
    val connection = DisplayConnection.hardware(0, 0, 4_000_000, SysfsOutputPin(25), SysfsOutputPin(17), null, WireMode.SIMPLEX) // open display connection, (bus, device, speedHz, dc, res, busy=null, wireMode)
    val lcd = UC1701Minimal(connection) // construct driver, (connection) → UC1701Minimal
                                        // width 102, height 64, column offset 30, bias 9, ratio 7, contrast 16

    lcd.clear() // clear framebuffer, () → Unit
    for (x in 0 until 102) {
        lcd.setPixel(x, 0) // set pixel, (x 0..101, y 0..63, on=true) → Unit
        lcd.setPixel(x, 63) // set pixel, (x 0..101, y 0..63, on=true) → Unit
        lcd.setPixel(x, x / 2) // set pixel, (x 0..101, y 0..63, on=true) → Unit
    }
    for (y in 0 until 64) {
        lcd.setPixel(0, y) // set pixel, (x 0..101, y 0..63, on=true) → Unit
        lcd.setPixel(101, y) // set pixel, (x 0..101, y 0..63, on=true) → Unit
    }
    lcd.show() // send framebuffer to the display, () → Unit
    connection.close() // close the connection, () → Unit
}
