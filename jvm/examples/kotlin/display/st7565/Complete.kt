///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-kotlin:${periph.version:RELEASE}

import it.uhde.periph.connection.DisplayConnection
import it.uhde.periph.connection.SysfsOutputPin
import it.uhde.periph.connection.WireMode
import it.uhde.periph.chips.display.ST7565Full

// ST7565 complete example: 128 x 64 monochrome LCD (EA DOGM128 or similar) on a Raspberry Pi.
// Wiring: SI=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS1B=GPIO8 (CE0), A0=GPIO25, RSTB=GPIO17.
// Complete: every Full method (setNLine / setHighPower exist only on the ST7567 classes).

fun main() {
    val connection = DisplayConnection.hardware(0, 0, 4_000_000, SysfsOutputPin(25), SysfsOutputPin(17), null, WireMode.SIMPLEX) // open display connection, (bus, device, speedHz, dc, res, busy=null, wireMode)
    val lcd = ST7565Full(connection) // construct driver, (connection) → ST7565Full
                                     // width 128, height 64, column offset 4, bias 9, ratio 6.5, contrast 22

    lcd.clear() // clear framebuffer, () → Unit
                // the panel is unchanged until show()
    lcd.fill(true) // fill framebuffer, (on) → Unit
    lcd.fill(false) // fill framebuffer, (on) → Unit
    lcd.drawRect(0, 0, 128, 64, true, false) // draw rectangle, (x, y, w, h, on, fill) → Unit
    lcd.drawLine(0, 0, 127, 63, true) // draw line, (x0, y0, x1, y1, on) → Unit
    lcd.drawRect(10, 10, 30, 20, true, true) // draw rectangle, (x, y, w, h, on, fill) → Unit
    lcd.setPixel(64, 32, true) // set pixel, (x, y, on) → Unit
    val lit = lcd.getPixel(64, 32) // read framebuffer pixel, (x, y) → boolean
                                   // reads the framebuffer, not the panel
    lcd.blit(100, 16, intArrayOf(0x3C, 0x42, 0x81, 0xA5, 0x81, 0xA5, 0x99, 0x42).map { it.toByte() }.toByteArray(), 1) // copy bitmap, (x, y multiple of 8, columns, heightPages) → Unit
    lcd.show() // send framebuffer to the display, () → Unit
    Thread.sleep(2000)
    lcd.showPage(2) // send one framebuffer page, (page 0..7) → Unit
    lcd.writeIcons(ByteArray(128)) // write the icon line, (width bytes, bit 0 used) → Unit

    // Contrast: the ratio is the coarse control, the electronic volume the fine one.
    lcd.setContrast(30) // set electronic volume, (value 0..63) → Unit
    lcd.setRegulationRatio(6.0) // set regulator resistor ratio, (ratio 3.0..6.5 step 0.5) → Unit
    lcd.setBias(7) // set LCD bias, (7 or 9) → Unit
    Thread.sleep(1000)
    lcd.setBias(9) // set LCD bias, (7 or 9) → Unit
    lcd.setRegulationRatio(6.5) // set regulator resistor ratio, (ratio 3.0..6.5 step 0.5) → Unit
    lcd.setContrast(22) // set electronic volume, (value 0..63) → Unit
    lcd.setBooster(4) // set booster level, (4, 5 or 6) → Unit
                      // on the ST7565R it must match the capacitor wiring
    lcd.setPower(true, true, true) // power control, (booster, regulator, follower) → Unit

    // Display modes and orientation.
    lcd.setInvert(true) // invert display, (on) → Unit
    Thread.sleep(1000)
    lcd.setInvert(false) // invert display, (on) → Unit
    lcd.setAllOn(true) // force all pixels on, (on) → Unit
    Thread.sleep(1000)
    lcd.setAllOn(false) // force all pixels on, (on) → Unit
    lcd.setFlip(true, true) // mirror display, (horizontal, vertical) → Unit
                            // relative to the configured orientation
    Thread.sleep(1500)
    lcd.setFlip(false, false) // mirror display, (horizontal, vertical) → Unit
    for (line in 0 until 64 step 2) {
        lcd.setStartLine(line) // scroll the image up, (line 0..63) → Unit
        Thread.sleep(50)
    }
    lcd.setStartLine(0) // scroll the image up, (line 0..63) → Unit

    // Power, maintenance and raw commands.
    lcd.setDisplay(false) // display on/off, (on) → Unit
    Thread.sleep(1000)
    lcd.setDisplay(true) // display on/off, (on) → Unit
    lcd.sleep() // enter power save, () → Unit
                // allow 250 ms before removing power
    Thread.sleep(1000)
    lcd.wake() // leave power save, () → Unit
    lcd.refresh() // refresh the controller, () → Unit
                  // software reset, every cached setting again, then the picture
    lcd.sendCommand(0xE3) // send raw command stream, (bytes...) → Unit
                          // NOP
    // lcd.setNLine(13)       // N-line inversion, (lines 0..32) → Unit — ST7567A classes only
    // lcd.setHighPower(true) // high-power mode, (on) → Unit — ST7567A classes only
    println("pixel read back: $lit")
    connection.close() // close the connection, () → Unit
}
