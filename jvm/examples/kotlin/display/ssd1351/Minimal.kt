///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-kotlin:1.7.0

import it.uhde.periph.connection.DisplayConnection
import it.uhde.periph.connection.SysfsOutputPin
import it.uhde.periph.connection.WireMode
import it.uhde.periph.chips.display.Ssd1351Minimal

// SSD1351 minimal example: Waveshare 1.5inch RGB OLED on a Raspberry Pi.
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17 (no BUSY line).
// Minimal use: eight colour bars and a white frame, sent once.

fun main() {
    val dc = SysfsOutputPin(25)                                                                             // create D/C# pin, (gpio=25) → OutputPin
    val res = SysfsOutputPin(17)                                                                            // create RES# pin, (gpio=17) → OutputPin
    val connection = DisplayConnection.hardware(0, 0, 8000000, dc, res, null, WireMode.SIMPLEX)             // open display connection, (bus, device, speedHz, dc, res, busy=null, wireMode)
    val oled = Ssd1351Minimal(connection, 128, 128, 0x44)                                                   // construct driver, (connection, width, height, remap) → Ssd1351Minimal
    val bars = intArrayOf(Ssd1351Minimal.WHITE, Ssd1351Minimal.YELLOW, Ssd1351Minimal.CYAN, Ssd1351Minimal.GREEN, Ssd1351Minimal.MAGENTA, Ssd1351Minimal.RED, Ssd1351Minimal.BLUE, Ssd1351Minimal.BLACK)
    for (y in 0 until 128) {
        for (x in 0 until 128) {
            oled.setPixel(x, y, bars[x / 16])                                                               // set one pixel, (x, y, color)
        }
    }
    for (x in 0 until 128) {
        oled.setPixel(x, 0, Ssd1351Minimal.WHITE)                                                           // set one pixel, (x, y, color)
        oled.setPixel(x, 127, Ssd1351Minimal.WHITE)                                                         // set one pixel, (x, y, color)
    }
    oled.show()                                                                                             // send framebuffer, () → void
    connection.close()
}
