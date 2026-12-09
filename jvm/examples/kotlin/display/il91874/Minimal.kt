///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2

import it.uhde.periph.connection.DisplayConnection
import it.uhde.periph.connection.PollingInputPin
import it.uhde.periph.connection.SysfsOutputPin
import it.uhde.periph.connection.WireMode
import it.uhde.periph.chips.display.Il91874Minimal

// IL91874 minimal example: 320 x 300 B/W e-paper panel on a Raspberry Pi.
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17, BUSY=GPIO24.
// Each refresh blocks for tens of seconds.

fun main() {
    val dc = SysfsOutputPin(25)                                                                  // create D/C# pin, (gpio=25) → OutputPin
    val res = SysfsOutputPin(17)                                                                 // create RES# pin, (gpio=17) → OutputPin
    val busy = PollingInputPin("/dev/gpiochip0", 24)                                             // create BUSY_N pin, (chip, line=24) → InputPin
    val connection = DisplayConnection.hardware(0, 0, 4000000, dc, res, busy, WireMode.SIMPLEX)  // open display connection, (bus, device, speedHz, dc, res, busy, wireMode)
    val epd = Il91874Minimal(connection)                                                         // construct driver, (connection) → Il91874Minimal
    epd.clear(Il91874Minimal.WHITE)                                                              // fill framebuffer, (color=WHITE) → void
    epd.setPixel(10, 10, Il91874Minimal.BLACK)                                                   // set one pixel, (x, y, color=BLACK) → void
    for (x in 20 until 120) epd.setPixel(x, 40, Il91874Minimal.BLACK)                              // set one pixel, (x, y, color=BLACK) → void
    epd.show()                                                                                   // refresh panel (tens of seconds), () → void
    epd.sleep()                                                                                  // enter deep sleep, () → void
    connection.close()
}
