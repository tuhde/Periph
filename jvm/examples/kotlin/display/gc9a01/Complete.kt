///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-kotlin:${periph.version:RELEASE}

import it.uhde.periph.connection.DisplayConnection
import it.uhde.periph.connection.SysfsOutputPin
import it.uhde.periph.connection.WireMode
import it.uhde.periph.chips.display.Gc9a01Full
import it.uhde.periph.chips.display.MipiTftMinimal

// GC9A01 complete example: every Full method on a round 240 x 240 TFT module.
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RES=GPIO17, BL=GPIO24.

fun main() {
    val connection = DisplayConnection.hardware(0, 0, 10_000_000, SysfsOutputPin(25), SysfsOutputPin(17), null, WireMode.SIMPLEX) // open display connection, (bus, device, speedHz, dc, res, busy=null, wireMode)
        .withBacklight(SysfsOutputPin(24))                                                                  // attach backlight, (pin) → DisplayConnection
    val tft = Gc9a01Full(connection)                                                              // construct driver, (connection, rotation=0, mirrorX=true, invert=true, bgr=true) → Gc9a01Full
    println("${tft.width()} x ${tft.height()}")                                                             // logical size, () → int
    tft.fill(MipiTftMinimal.BLACK)                                                                          // fill screen, (color) → Unit
    tft.fillRect(60, 40, 60, 40, MipiTftMinimal.RED)                                                        // fill rectangle, (x, y, w, h, color) → Unit
                                                                                                            // clipped to the screen; fully off screen sends nothing
    tft.drawPixel(120, 30, MipiTftMinimal.WHITE)                                                               // set one pixel, (x, y, color) → Unit
    tft.drawHLine(20, 90, 200, MipiTftMinimal.YELLOW)                                                        // horizontal line, (x, y, length, color) → Unit
    tft.drawVLine(120, 20, 200, MipiTftMinimal.CYAN)                                                         // vertical line, (x, y, length, color) → Unit
    tft.drawLine(40, 40, 199, 199, MipiTftMinimal.GREEN)                                                      // line, (x0, y0, x1, y1, color) → Unit
                                                                                                            // Bresenham, straight runs are sent as one window
    tft.drawRect(80, 80, 80, 60, MipiTftMinimal.MAGENTA, false)                                             // rectangle, (x, y, w, h, color, fill) → Unit
    tft.drawRect(90, 90, 60, 40, MipiTftMinimal.color565(255, 128, 0), true)                                // filled rectangle, (x, y, w, h, color, fill) → Unit
                                                                                                            // color565 packs (r, g, b) → RGB565
    val sprite = ShortArray(256) { (if ((it / 16 + it % 16) and 1 != 0) MipiTftMinimal.WHITE else MipiTftMinimal.BLUE).toShort() }
    tft.blit(60, 170, 16, 16, sprite)                                                                       // copy bitmap, (x, y, w, h, pixels) → Unit
                                                                                                            // also takes big-endian bytes
    val row = ShortArray(120) { MipiTftMinimal.color565(it * 2, it * 2, it * 2).toShort() }
    tft.beginPixels(60, 190, 120, 16)                                                                       // open memory write, (x, y, w, h) → Unit
                                                                                                            // window must lie inside the screen
    repeat(15) { tft.writePixels(row) }                                                                     // append pixels, (pixels) → Unit
    tft.writePixels(ByteArray(240))                                                                         // append pixels, (data) → Unit
    tft.endPixels()                                                                                         // close memory write, () → Unit
    Thread.sleep(2000)

    tft.setRotation(1)                                                                                      // orientation, (rotation 0..3) → Unit
                                                                                                            // MADCTL; the screen is not redrawn
    tft.fillRect(0, 0, 40, 20, MipiTftMinimal.RED)                                                          // fill rectangle, (x, y, w, h, color) → Unit
    tft.setRotation(0)                                                                                      // orientation, (rotation 0..3) → Unit
    tft.setColorOrder(false)                                                                                // colour order, (bgr) → Unit
    Thread.sleep(1000)
    tft.setColorOrder(true)                                                                                 // colour order, (bgr) → Unit
    tft.setInversion(false)                                                                                  // inversion, (on) → Unit
    Thread.sleep(1000)
    tft.setInversion(true)                                                                                 // inversion, (on) → Unit

    tft.setScrollArea(20, 20)                                                                               // scroll areas, (top, bottom) → Unit
                                                                                                            // fixed rows at top and bottom; rotation 0 only
    for (offset in 0..200 step 4) {
        tft.scroll(offset)                                                                                  // scroll, (offset) → Unit
        Thread.sleep(10)
    }
    tft.scrollOff()                                                                                         // leave scroll mode, () → Unit
    tft.setPartialArea(60, 179)                                                                             // partial area, (firstRow, lastRow) → Unit
    Thread.sleep(1000)
    tft.partialOff()                                                                                        // normal mode, () → Unit
    tft.setIdle(true)                                                                                       // idle mode (8 colours), (on) → Unit
    Thread.sleep(1000)
    tft.setIdle(false)                                                                                      // idle mode (8 colours), (on) → Unit
    tft.setTearing(true, false)                                                                             // TE output, (on, hblank) → Unit
    tft.setTearing(false, false)                                                                            // TE output, (on, hblank) → Unit
    try {
        tft.setGammaCurve(1)                                                                            // gamma curve, (curve) → Unit
    } catch (e: IllegalArgumentException) { // not supported: the GC9A01 has no gamma curves
        println(e.message)
    }

    tft.setBrightness(128)                                                                              // display brightness, (value 0..255) → Unit
                                                                                                        // only visible if the backlight is driven from LEDPWM
    tft.setDotInversion(2)                                                                              // drive inversion, (dots 0, 1, 2, 4, 8) → Unit
    tft.setDotInversion(4)                                                                              // drive inversion, (dots 0, 1, 2, 4, 8) → Unit
    tft.setPowerControl(19, 19, 34)                                                                     // grayscale voltages, (vreg1a 0..127, vreg1b 0..127, vrh 0..63) → Unit
    val positive = byteArrayOf(0x45, 0x09, 0x08, 0x08, 0x26, 0x2A, 0x43, 0x70, 0x72, 0x36, 0x37, 0x6F)
    val negative = byteArrayOf(0x45, 0x09, 0x08, 0x08, 0x26, 0x2A, 0x43, 0x70, 0x72, 0x36, 0x37, 0x6F)
    tft.setGammaTable(positive, negative)                                                               // gamma tables, (positive 12 B, negative 12 B) → Unit

    try {
        println(tft.readId().contentToString())                                                             // read ID bytes, () → IntArray
    } catch (e: UnsupportedOperationException) {
        println("readId needs a half-duplex wire mode")
    }

    tft.displayOff()                                                                                        // blank display, () → Unit
    tft.displayOn()                                                                                         // show display, () → Unit
    tft.setBacklight(false)                                                                                 // backlight, (on) → Unit
    tft.setBacklight(true)                                                                                  // backlight, (on) → Unit
    tft.sendCommand(0x13)                                                                                   // raw command, (cmd, params...) → Unit
    tft.sleep()                                                                                             // sleep, () → Unit
    Thread.sleep(1000)
    tft.wake()                                                                                              // wake, () → Unit
    connection.close()
}
