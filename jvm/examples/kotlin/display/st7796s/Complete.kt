///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-kotlin:${periph.version:RELEASE}

import it.uhde.periph.connection.DisplayConnection
import it.uhde.periph.connection.SysfsOutputPin
import it.uhde.periph.connection.WireMode
import it.uhde.periph.chips.display.St7796sFull
import it.uhde.periph.chips.display.MipiTftMinimal

// ST7796S complete example: every Full method on a 320 x 480 TFT module.
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RES=GPIO17, BL=GPIO24.

fun main() {
    val connection = DisplayConnection.hardware(0, 0, 15_000_000, SysfsOutputPin(25), SysfsOutputPin(17), null, WireMode.SIMPLEX) // open display connection, (bus, device, speedHz, dc, res, busy=null, wireMode)
        .withBacklight(SysfsOutputPin(24))                                                                  // attach backlight, (pin) → DisplayConnection
    val tft = St7796sFull(connection)                                                              // construct driver, (connection, rotation=0, mirrorX=true, invert=false, bgr=true) → St7796sFull
    println("${tft.width()} x ${tft.height()}")                                                             // logical size, () → int
    tft.fill(MipiTftMinimal.BLACK)                                                                          // fill screen, (color) → Unit
    tft.fillRect(10, 10, 60, 40, MipiTftMinimal.RED)                                                        // fill rectangle, (x, y, w, h, color) → Unit
                                                                                                            // clipped to the screen; fully off screen sends nothing
    tft.drawPixel(5, 5, MipiTftMinimal.WHITE)                                                               // set one pixel, (x, y, color) → Unit
    tft.drawHLine(0, 60, 320, MipiTftMinimal.YELLOW)                                                        // horizontal line, (x, y, length, color) → Unit
    tft.drawVLine(160, 0, 480, MipiTftMinimal.CYAN)                                                         // vertical line, (x, y, length, color) → Unit
    tft.drawLine(0, 0, 319, 479, MipiTftMinimal.GREEN)                                                      // line, (x0, y0, x1, y1, color) → Unit
                                                                                                            // Bresenham, straight runs are sent as one window
    tft.drawRect(80, 80, 80, 60, MipiTftMinimal.MAGENTA, false)                                             // rectangle, (x, y, w, h, color, fill) → Unit
    tft.drawRect(90, 90, 60, 40, MipiTftMinimal.color565(255, 128, 0), true)                                // filled rectangle, (x, y, w, h, color, fill) → Unit
                                                                                                            // color565 packs (r, g, b) → RGB565
    val sprite = ShortArray(256) { (if ((it / 16 + it % 16) and 1 != 0) MipiTftMinimal.WHITE else MipiTftMinimal.BLUE).toShort() }
    tft.blit(20, 200, 16, 16, sprite)                                                                       // copy bitmap, (x, y, w, h, pixels) → Unit
                                                                                                            // also takes big-endian bytes
    val row = ShortArray(120) { MipiTftMinimal.color565(it * 2, it * 2, it * 2).toShort() }
    tft.beginPixels(60, 240, 120, 16)                                                                       // open memory write, (x, y, w, h) → Unit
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
    tft.setInversion(true)                                                                                  // inversion, (on) → Unit
    Thread.sleep(1000)
    tft.setInversion(false)                                                                                 // inversion, (on) → Unit

    tft.setScrollArea(20, 20)                                                                               // scroll areas, (top, bottom) → Unit
                                                                                                            // fixed rows at top and bottom; rotation 0 only
    for (offset in 0..440 step 4) {
        tft.scroll(offset)                                                                                  // scroll, (offset) → Unit
        Thread.sleep(10)
    }
    tft.scrollOff()                                                                                         // leave scroll mode, () → Unit
    tft.setPartialArea(120, 359)                                                                             // partial area, (firstRow, lastRow) → Unit
    Thread.sleep(1000)
    tft.partialOff()                                                                                        // normal mode, () → Unit
    tft.setIdle(true)                                                                                       // idle mode (8 colours), (on) → Unit
    Thread.sleep(1000)
    tft.setIdle(false)                                                                                      // idle mode (8 colours), (on) → Unit
    tft.setTearing(true, false)                                                                             // TE output, (on, hblank) → Unit
    tft.setTearing(false, false)                                                                            // TE output, (on, hblank) → Unit
    try {
        tft.setGammaCurve(1)                                                                        // gamma curve, (curve) → Unit
    } catch (e: IllegalArgumentException) { // not supported: the ST7796S has no gamma curves
        println(e.message)
    }
    tft.setBrightness(128)                                                                          // display brightness, (value 0..255) → Unit
    tft.setContentAdaptive(1)                                                                       // adaptive brightness, (mode 0..3) → Unit
    tft.setFrameRate(10, 16, 0)                                                                     // frame rate 60 Hz, (frs=10, rtna=16, diva=0) → Unit
    tft.setDotInversion(1)                                                                          // drive inversion, (dots 0, 1, 2) → Unit
    tft.setPowerControl(6)                                                                          // grayscale voltage, (vrh 0..39) → Unit
    tft.setGateVoltages(2, 5)                                                                       // gate voltages, (vghs 0..7, vgls 0..7) → Unit
    tft.setVcom(24)                                                                                 // VCOM level, (vcmp 0..63) → Unit
    tft.setVcomOffset(0)                                                                            // VCOM offset, (offset -32..31) → Unit
    val positive = byteArrayOf(0xF0.toByte(), 0x09, 0x0B, 0x06, 0x04, 0x15, 0x2F, 0x54, 0x42, 0x3C, 0x17, 0x14, 0x18, 0x1B)
    val negative = byteArrayOf(0xE0.toByte(), 0x09, 0x0B, 0x06, 0x04, 0x03, 0x2B, 0x43, 0x42, 0x3B, 0x16, 0x14, 0x17, 0x1B)
    tft.setGammaTable(positive, negative)                                                           // gamma tables, (positive 14 B, negative 14 B) → Unit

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
