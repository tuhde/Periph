///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-kotlin:${periph.version:RELEASE}

import it.uhde.periph.connection.DisplayConnection
import it.uhde.periph.connection.SysfsOutputPin
import it.uhde.periph.connection.WireMode
import it.uhde.periph.chips.display.UC1701Full

// UC1701 complete example: 102 x 64 monochrome LCD (EA DOGS102) on a Raspberry Pi.
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCK=GPIO11, CS0=GPIO8 (CE0), CD=GPIO25, RST=GPIO17.
// Complete: every Full method (the NT7534 classes swap setTempCompensation for setNLine).

fun main() {
    val connection = DisplayConnection.hardware(0, 0, 4_000_000, SysfsOutputPin(25), SysfsOutputPin(17), null, WireMode.SIMPLEX) // open display connection, (bus, device, speedHz, dc, res, busy=null, wireMode)
    val lcd = UC1701Full(connection) // construct driver, (connection) → UC1701Full
                                     // width 102, height 64, column offset 30, bias 9, ratio 7, contrast 16

    lcd.clear() // clear framebuffer, () → Unit
                // the panel is unchanged until show()
    lcd.fill(true) // fill framebuffer, (on) → Unit
    lcd.fill(false) // fill framebuffer, (on) → Unit
    lcd.drawRect(0, 0, 102, 64, true, false) // draw rectangle, (x, y, w, h, on, fill) → Unit
    lcd.drawLine(0, 0, 101, 63, true) // draw line, (x0, y0, x1, y1, on) → Unit
    lcd.drawRect(10, 10, 30, 20, true, true) // draw rectangle, (x, y, w, h, on, fill) → Unit
    lcd.setPixel(51, 32, true) // set pixel, (x, y, on) → Unit
    val lit = lcd.getPixel(51, 32) // read framebuffer pixel, (x, y) → boolean
                                   // reads the framebuffer, not the panel
    lcd.blit(80, 16, intArrayOf(0x3C, 0x42, 0x81, 0xA5, 0x81, 0xA5, 0x99, 0x42).map { it.toByte() }.toByteArray(), 1) // copy bitmap, (x, y multiple of 8, columns, heightPages) → Unit
    lcd.show() // send framebuffer to the display, () → Unit
    Thread.sleep(2000)
    lcd.showPage(2) // send one framebuffer page, (page 0..7) → Unit
    lcd.writeIcons(ByteArray(102)) // write the icon line, (width bytes, bit 0 used) → Unit

    // Contrast: the ratio is the coarse control, the electronic volume the fine one.
    lcd.setContrast(24) // set electronic volume, (value 0..63) → Unit
                        // at ratios 5..7 limited to 62, 48 and 37 (VLCD below 11.5 V)
    lcd.setResistorRatio(6) // set regulator resistor ratio, (ratio code 0..7) → Unit
    lcd.setBias(7) // set LCD bias, (7 or 9) → Unit
    Thread.sleep(1000)
    lcd.setBias(9) // set LCD bias, (7 or 9) → Unit
    lcd.setResistorRatio(7) // set regulator resistor ratio, (ratio code 0..7) → Unit
    lcd.setContrast(16) // set electronic volume, (value 0..63) → Unit
    lcd.setTempCompensation(-0.05) // set temperature compensation, (-0.05 or -0.11 %/°C) → Unit
                                     // UC1701 only
    lcd.setTempCompensation(-0.11) // set temperature compensation, (-0.05 or -0.11 %/°C) → Unit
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
                // display off, all pixels on
    Thread.sleep(1000)
    lcd.wake() // leave power save, () → Unit
    lcd.refresh() // refresh the controller, () → Unit
                  // software reset, every cached setting again, then the picture
    lcd.sendCommand(0xE3) // send raw command stream, (bytes...) → Unit
                          // NOP
    // lcd.setNLine(13)       // N-line inversion, (lines 0..32) → Unit — NT7534Full only, in place of setTempCompensation
    // lcd.sendCommand(0xE2)  // before cutting power: discharges the LCD capacitors
    println("pixel read back: $lit")
    connection.close() // close the connection, () → Unit
}
