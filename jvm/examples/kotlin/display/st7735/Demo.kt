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
import it.uhde.periph.chips.display.St7735Minimal

// ST7735 demo: test card and motion on a 1.8" 128 x 160 panel.
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RES=GPIO17, BL=GPIO24.
// Colour bars, ramps and a one-pixel frame show whether colours and preset are right; then partial
// redraw, hardware scrolling and all four rotations.

val PANEL = St7735Minimal.Panel.GREEN_128X160 // other presets work unchanged

/** White one-pixel frame and both diagonals; a shifted picture means the wrong preset. */
fun frame(tft: St7735Full) {
    val w = tft.width()
    val h = tft.height()
    tft.drawRect(0, 0, w, h, MipiTftMinimal.WHITE)                                                          // rectangle outline, (x, y, w, h, color) → Unit
    tft.drawLine(0, 0, w - 1, h - 1, MipiTftMinimal.WHITE)                                                  // line, (x0, y0, x1, y1, color) → Unit
    tft.drawLine(0, h - 1, w - 1, 0, MipiTftMinimal.WHITE)                                                  // line, (x0, y0, x1, y1, color) → Unit
}

fun main() {
    val connection = DisplayConnection.hardware(0, 0, 15_000_000, SysfsOutputPin(25), SysfsOutputPin(17), null, WireMode.SIMPLEX) // open display connection, (bus, device, speedHz, dc, res, busy=null, wireMode)
        .withBacklight(SysfsOutputPin(24))                                                                  // attach backlight, (pin) → DisplayConnection
    val tft = St7735Full(connection, PANEL)                                                         // construct driver, (connection, panel) → St7735Full
    val width = tft.width()
    val height = tft.height()

    val start = System.nanoTime()
    tft.fill(MipiTftMinimal.BLACK)                                                                          // fill screen, (color) → Unit
    println("full-screen fill: ${(System.nanoTime() - start) / 1_000_000} ms")

    // Eight vertical colour bars in the top half
    val bar = width / 8
    val colors = intArrayOf(MipiTftMinimal.WHITE, MipiTftMinimal.YELLOW, MipiTftMinimal.CYAN, MipiTftMinimal.GREEN,
        MipiTftMinimal.MAGENTA, MipiTftMinimal.RED, MipiTftMinimal.BLUE, MipiTftMinimal.BLACK)
    for ((i, color) in colors.withIndex()) {
        tft.fillRect(i * bar, 0, bar, height / 2, color)                                                    // fill rectangle, (x, y, w, h, color) → Unit
    }

    // Red, green, blue and gray ramps in the bottom half, streamed from a one-row buffer
    val rampHeight = height / 8
    val row = ShortArray(width)
    val masks = listOf(Triple(1, 0, 0), Triple(0, 1, 0), Triple(0, 0, 1), Triple(1, 1, 1))
    for ((band, mask) in masks.withIndex()) {
        for (x in 0 until width) {
            val level = x * 255 / (width - 1)
            row[x] = MipiTftMinimal.color565(level * mask.first, level * mask.second, level * mask.third).toShort()
        }
        tft.beginPixels(0, height / 2 + band * rampHeight, width, rampHeight)                               // open memory write, (x, y, w, h) → Unit
        repeat(rampHeight) { tft.writePixels(row) }                                                         // append pixels, (pixels) → Unit
        tft.endPixels()                                                                                     // close memory write, () → Unit
    }
    frame(tft)
    Thread.sleep(2000)

    // Bouncing 24 x 24 square: only its old position is erased
    val size = 24
    var x = 1
    var y = 1
    var dx = 3
    var dy = 2
    repeat(200) {
        val oldX = x
        val oldY = y
        if (x + dx < 0 || x + dx > width - size) dx = -dx
        if (y + dy < 0 || y + dy > height - size) dy = -dy
        x += dx
        y += dy
        tft.fillRect(oldX, oldY, size, size, MipiTftMinimal.BLACK)                                          // fill rectangle, (x, y, w, h, color) → Unit
        tft.fillRect(x, y, size, size, MipiTftMinimal.YELLOW)                                               // fill rectangle, (x, y, w, h, color) → Unit
        Thread.sleep(10)
    }

    // Scroll the whole picture once around in hardware
    tft.setScrollArea(0, 0)                                                                                 // scroll areas, (top, bottom) → Unit
    for (offset in 0..height) {
        tft.scroll(offset)                                                                                  // scroll, (offset) → Unit
        Thread.sleep(8)
    }
    tft.scrollOff()                                                                                         // leave scroll mode, () → Unit

    // All four orientations, each with the frame and a corner mark at the logical origin
    for (rotation in 0..3) {
        tft.setRotation(rotation)                                                                           // orientation, (rotation 0..3) → Unit
        tft.fill(MipiTftMinimal.BLACK)                                                                      // fill screen, (color) → Unit
        frame(tft)
        tft.fillRect(4, 4, 24, 12, MipiTftMinimal.RED)                                                      // fill rectangle, (x, y, w, h, color) → Unit
        Thread.sleep(1500)
    }

    tft.sleep()                                                                                             // sleep, () → Unit
    connection.close()
}
