///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-kotlin:1.7.0

import it.uhde.periph.connection.DisplayConnection
import it.uhde.periph.connection.SysfsOutputPin
import it.uhde.periph.connection.WireMode
import it.uhde.periph.chips.display.St7789Minimal
import it.uhde.periph.chips.display.MipiTftMinimal

// ST7789 minimal example: 240 x 320 IPS TFT module on a Raspberry Pi.
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RES=GPIO17, BL=GPIO24.
// Minimal use: fills, a rectangle, a pixel and a colour sweep.

fun main() {
    val connection = DisplayConnection.hardware(0, 0, 32_000_000, SysfsOutputPin(25), SysfsOutputPin(17), null, WireMode.SIMPLEX) // open display connection, (bus, device, speedHz, dc, res, busy=null, wireMode)
        .withBacklight(SysfsOutputPin(24))                                                                  // attach backlight, (pin) → DisplayConnection
    val tft = St7789Minimal(connection, 240, 320)                                                           // construct driver, (connection, width, height) → St7789Minimal
    tft.fill(MipiTftMinimal.BLUE)                                                                          // fill screen, (color) → Unit
    tft.fillRect(20, 20, 100, 60, MipiTftMinimal.RED)                                                      // fill rectangle, (x, y, w, h, color) → Unit
    tft.drawPixel(120, 160, MipiTftMinimal.WHITE)                                                          // set one pixel, (x, y, color) → Unit
    for (n in 0 until 256 step 8) {
        val color = MipiTftMinimal.color565(n, 255 - n, 128)                                                // pack RGB888, (r, g, b) → Int RGB565
        tft.fillRect(20, 100, 200, 40, color)                                                               // fill rectangle, (x, y, w, h, color) → Unit
        Thread.sleep(50)
    }
    connection.close()
}
