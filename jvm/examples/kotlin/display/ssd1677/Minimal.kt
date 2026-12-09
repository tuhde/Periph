///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2

import it.uhde.periph.connection.DisplayConnection
import it.uhde.periph.connection.PollingInputPin
import it.uhde.periph.connection.SysfsOutputPin
import it.uhde.periph.connection.WireMode
import it.uhde.periph.chips.display.SSD1677Minimal

// SSD1677 minimal example: SSD1677 800 x 480 e-paper panel on a Raspberry Pi.
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17, BUSY=GPIO24.
// CS# is framed by the kernel spidev driver, so it is released between a command and its data.
// Each refresh blocks for several seconds.

fun main() {
    val dc = SysfsOutputPin(25)                                                                  // create D/C# pin, (gpio=25) → OutputPin
    val res = SysfsOutputPin(17)                                                                 // create RES# pin, (gpio=17) → OutputPin
    val busy = PollingInputPin("/dev/gpiochip0", 24)                                             // create BUSY pin, (chip, line=24) → InputPin
    val connection = DisplayConnection.hardware(0, 0, 4000000, dc, res, busy, WireMode.SIMPLEX)
        .withResetTiming(10000, 10)                                                              // open display connection, (bus, device, speedHz, dc, res, busy, wireMode), reset (pulseUs µs, settleMs ms)
    val epd = SSD1677Minimal(connection, 800, 480, 60000L)                                       // construct driver, (connection, width=800, height=480, busyTimeoutMs=60000 ms) → SSD1677Minimal
    epd.clear(SSD1677Minimal.WHITE)                                                              // fill framebuffer, (color=WHITE) → void
    epd.setPixel(10, 10, SSD1677Minimal.BLACK)                                                   // set one pixel, (x, y, color=BLACK) → void
    for (x in 20 until 120) epd.setPixel(x, 40, SSD1677Minimal.RED)                              // set one pixel, (x, y, color=BLACK) → void
    epd.show()                                                                                   // refresh panel (several seconds), () → void
    epd.sleep()                                                                                  // enter deep sleep, () → void
    connection.close()
}
