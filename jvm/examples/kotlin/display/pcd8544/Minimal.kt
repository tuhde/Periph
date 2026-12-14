///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-kotlin:${periph.version:RELEASE}

import it.uhde.periph.connection.DisplayConnection
import it.uhde.periph.connection.SysfsOutputPin
import it.uhde.periph.connection.WireMode
import it.uhde.periph.chips.display.PCD8544Minimal

// PCD8544 minimal example: 84 x 48 Nokia 5110 LCD module on a Raspberry Pi.
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CE=GPIO8 (CE0), DC=GPIO25, RST=GPIO17.
// Minimal use: a border and a diagonal on the 84 x 48 panel.

fun main() {
    val connection = DisplayConnection.hardware(0, 0, 4_000_000, SysfsOutputPin(25), SysfsOutputPin(17), null, WireMode.SIMPLEX) // open display connection, (bus, device, speedHz, dc, res, busy=null, wireMode)
    val lcd = PCD8544Minimal(connection) // construct driver, (connection, contrast=60 0..90, bias=3 0..7, tempCoefficient=0 0..3) → PCD8544Minimal

    lcd.clear() // clear framebuffer, () → Unit
    for (x in 0 until 84) {
        lcd.setPixel(x, 0) // set pixel, (x 0..83, y 0..47, on=true) → Unit
        lcd.setPixel(x, 47) // set pixel, (x 0..83, y 0..47, on=true) → Unit
        lcd.setPixel(x, x / 2) // set pixel, (x 0..83, y 0..47, on=true) → Unit
    }
    for (y in 0 until 48) {
        lcd.setPixel(0, y) // set pixel, (x 0..83, y 0..47, on=true) → Unit
        lcd.setPixel(83, y) // set pixel, (x 0..83, y 0..47, on=true) → Unit
    }
    lcd.show() // send framebuffer to the display, () → Unit
    connection.close() // close the connection, () → Unit
}
