///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-kotlin:1.7.0

import it.uhde.periph.connection.DisplayConnection
import it.uhde.periph.connection.SysfsOutputPin
import it.uhde.periph.connection.WireMode
import it.uhde.periph.chips.display.St7735Full
import it.uhde.periph.chips.display.MipiTftMinimal

// ST7735 complete example: every Full method on a 1.8" 128 x 160 TFT module.
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RES=GPIO17, BL=GPIO24.

fun main() {
    val connection = DisplayConnection.hardware(0, 0, 15_000_000, SysfsOutputPin(25), SysfsOutputPin(17), null, WireMode.SIMPLEX) // open display connection, (bus, device, speedHz, dc, res, busy=null, wireMode)
        .withBacklight(SysfsOutputPin(24))                                                                  // attach backlight, (pin) → DisplayConnection
    val tft = St7735Full(connection)                                                                        // construct driver, (connection) → St7735Full
    println("${tft.width()} x ${tft.height()}")                                                             // logical size, () → int
    tft.fill(MipiTftMinimal.BLACK)                                                                          // fill screen, (color) → Unit
    tft.fillRect(10, 10, 50, 30, MipiTftMinimal.RED)                                                        // fill rectangle, (x, y, w, h, color) → Unit
                                                                                                            // clipped to the screen; fully off screen sends nothing
    tft.drawPixel(5, 5, MipiTftMinimal.WHITE)                                                               // set one pixel, (x, y, color) → Unit
    tft.drawHLine(0, 45, 128, MipiTftMinimal.YELLOW)                                                        // horizontal line, (x, y, length, color) → Unit
    tft.drawVLine(64, 0, 160, MipiTftMinimal.CYAN)                                                          // vertical line, (x, y, length, color) → Unit
    tft.drawLine(0, 0, 127, 159, MipiTftMinimal.GREEN)                                                      // line, (x0, y0, x1, y1, color) → Unit
                                                                                                            // Bresenham, straight runs are sent as one window
    tft.drawRect(40, 55, 48, 36, MipiTftMinimal.MAGENTA, false)                                             // rectangle, (x, y, w, h, color, fill) → Unit
    tft.drawRect(48, 62, 32, 22, MipiTftMinimal.color565(255, 128, 0), true)                                // filled rectangle, (x, y, w, h, color, fill) → Unit
                                                                                                            // color565 packs (r, g, b) → RGB565
    val sprite = ShortArray(256) { (if ((it / 16 + it % 16) and 1 != 0) MipiTftMinimal.WHITE else MipiTftMinimal.BLUE).toShort() }
    tft.blit(10, 100, 16, 16, sprite)                                                                       // copy bitmap, (x, y, w, h, pixels) → Unit
                                                                                                            // also takes big-endian bytes
    val row = ShortArray(100) { MipiTftMinimal.color565(it * 2, it * 2, it * 2).toShort() }
    tft.beginPixels(14, 130, 100, 16)                                                                       // open memory write, (x, y, w, h) → Unit
                                                                                                            // window must lie inside the screen
    repeat(15) { tft.writePixels(row) }                                                                     // append pixels, (pixels) → Unit
    tft.writePixels(ByteArray(200))                                                                         // append pixels, (data) → Unit
    tft.endPixels()                                                                                         // close memory write, () → Unit
    Thread.sleep(2000)

    tft.setRotation(1)                                                                                      // orientation, (rotation 0..3) → Unit
                                                                                                            // MADCTL; the screen is not redrawn
    tft.fillRect(0, 0, 40, 20, MipiTftMinimal.RED)                                                          // fill rectangle, (x, y, w, h, color) → Unit
    tft.setRotation(0)                                                                                      // orientation, (rotation 0..3) → Unit
    tft.setColorOrder(false)                                                                                // colour order, (bgr) → Unit
    Thread.sleep(1000)
    tft.setColorOrder(true)                                                                                 // colour order, (bgr) → Unit
    tft.setInversion(true)                                                                                  // inversion, (on) → Unit
    Thread.sleep(1000)
    tft.setInversion(false)                                                                                 // inversion, (on) → Unit

    tft.setScrollArea(20, 20)                                                                               // scroll areas, (top, bottom) → Unit
                                                                                                            // fixed rows at top and bottom; rotation 0 only
    for (offset in 0..120 step 2) {
        tft.scroll(offset)                                                                                  // scroll, (offset) → Unit
        Thread.sleep(10)
    }
    tft.scrollOff()                                                                                         // leave scroll mode, () → Unit
    tft.setPartialArea(40, 119)                                                                             // partial area, (firstRow, lastRow) → Unit
    Thread.sleep(1000)
    tft.partialOff()                                                                                        // normal mode, () → Unit
    tft.setIdle(true)                                                                                       // idle mode (8 colours), (on) → Unit
    Thread.sleep(1000)
    tft.setIdle(false)                                                                                      // idle mode (8 colours), (on) → Unit
    tft.setTearing(true, false)                                                                             // TE output, (on, hblank) → Unit
    tft.setTearing(false, false)                                                                            // TE output, (on, hblank) → Unit
    tft.setGammaCurve(2)                                                                                    // gamma curve, (curve 1..4) → Unit
    tft.setGammaCurve(1)                                                                                    // gamma curve, (curve 1..4) → Unit

    tft.setFrameRate(1, 44, 45)                                                                             // frame rate, (rtna 0..15, front, back) → Unit
                                                                                                            // 1 = about 80 Hz at 160 lines
    tft.setInversionControl(true, true, true)                                                               // inversion type, (normal, idle, partial) → Unit
                                                                                                            // true = column, false = dot inversion
    tft.setPowerControl(5, 2, 2)                                                                            // analog supply, (avdd 0..7, vrhp 0..31, vrhn 0..31) → Unit
    tft.setGateVoltage(3, 1, 1)                                                                             // gate voltages, (vgh25 0..3, vgl 0..3, vgh 0..2) → Unit
    tft.setVcom(14)                                                                                         // VCOM, (code 0..63) → Unit
    val positive = byteArrayOf(0x02, 0x1C, 0x07, 0x12, 0x37, 0x32, 0x29, 0x2D, 0x29, 0x25, 0x2B, 0x39, 0x00, 0x01, 0x03, 0x10)
    val negative = byteArrayOf(0x03, 0x1D, 0x07, 0x06, 0x2E, 0x2C, 0x29, 0x2D, 0x2E, 0x2E, 0x37, 0x3F, 0x00, 0x00, 0x02, 0x10)
    tft.setGammaTable(positive, negative)                                                                   // gamma tables, (positive 16 B, negative 16 B) → Unit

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
