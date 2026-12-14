///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-kotlin:${periph.version:RELEASE}

import it.uhde.periph.connection.DisplayConnection
import it.uhde.periph.connection.SysfsOutputPin
import it.uhde.periph.connection.WireMode
import it.uhde.periph.chips.display.Ili9488Minimal
import it.uhde.periph.chips.display.MipiTftMinimal

// ILI9488 minimal example: 320 x 480 TFT module on a Raspberry Pi.
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RES=GPIO17, BL=GPIO24.
// Minimal use: fills, a rectangle, a pixel and a colour sweep.

fun main() {
    val connection = DisplayConnection.hardware(0, 0, 20_000_000, SysfsOutputPin(25), SysfsOutputPin(17), null, WireMode.SIMPLEX) // open display connection, (bus, device, speedHz, dc, res, busy=null, wireMode)
        .withBacklight(SysfsOutputPin(24))                                                                  // attach backlight, (pin) → DisplayConnection
    val tft = Ili9488Minimal(connection)                                                           // construct driver, (connection, rotation=0, mirrorX=true, invert=false, bgr=true) → Ili9488Minimal
    tft.fill(MipiTftMinimal.BLUE)                                                                          // fill screen, (color) → Unit
    tft.fillRect(40, 40, 160, 100, MipiTftMinimal.RED)                                                      // fill rectangle, (x, y, w, h, color) → Unit
    tft.drawPixel(160, 240, MipiTftMinimal.WHITE)                                                          // set one pixel, (x, y, color) → Unit
    for (n in 0 until 256 step 8) {
        val color = MipiTftMinimal.color565(n, 255 - n, 128)                                                // pack RGB888, (r, g, b) → Int RGB565
        tft.fillRect(40, 180, 240, 60, color)                                                               // fill rectangle, (x, y, w, h, color) → Unit
        Thread.sleep(50)
    }
    connection.close()
}
