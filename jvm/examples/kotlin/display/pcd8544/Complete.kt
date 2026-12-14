///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-kotlin:${periph.version:RELEASE}

import it.uhde.periph.connection.DisplayConnection
import it.uhde.periph.connection.SysfsOutputPin
import it.uhde.periph.connection.WireMode
import it.uhde.periph.chips.display.PCD8544Full

// PCD8544 complete example: 84 x 48 Nokia 5110 LCD module on a Raspberry Pi.
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CE=GPIO8 (CE0), DC=GPIO25, RST=GPIO17.
// Complete: every Full method - drawing, contrast, modes, power-down.

fun main() {
    val connection = DisplayConnection.hardware(0, 0, 4_000_000, SysfsOutputPin(25), SysfsOutputPin(17), null, WireMode.SIMPLEX) // open display connection, (bus, device, speedHz, dc, res, busy=null, wireMode)
    val lcd = PCD8544Full(connection) // construct driver, (connection, contrast=60 0..90, bias=3 0..7, tempCoefficient=0 0..3) → PCD8544Full

    // Contrast troubleshooting: blank screen → VOP too low, solid black → too high; adjust
    // contrast first, then bias (many Nokia modules use bias 4).

    // Framebuffer drawing: everything is composed in RAM and sent with show().
    lcd.clear() // clear framebuffer, () → Unit
    // the panel is unchanged until show()
    lcd.fill(true) // fill framebuffer, (on) → Unit
    lcd.fill(false) // fill framebuffer, (on) → Unit
    lcd.drawRect(0, 0, 84, 48, true, false) // draw rectangle, (x, y, w, h, on, fill) → Unit
    lcd.drawLine(0, 0, 83, 47, true) // draw line, (x0, y0, x1, y1, on) → Unit
    lcd.drawRect(6, 6, 20, 14, true, true) // draw rectangle, (x, y, w, h, on, fill) → Unit
    lcd.setPixel(42, 24, true) // set pixel, (x, y, on) → Unit
    val lit = lcd.getPixel(42, 24) // read framebuffer pixel, (x, y) → boolean
    // reads the framebuffer, not the panel
    val icon = intArrayOf(0x3C, 0x42, 0x81, 0xA5, 0x81, 0xA5, 0x99, 0x42).map { it.toByte() }.toByteArray()
    lcd.blit(60, 16, icon, 1) // copy bitmap, (x, y multiple of 8, columns, heightPages) → Unit
    lcd.show() // send framebuffer to the display, () → Unit
    Thread.sleep(2000)
    lcd.showPage(2) // send one framebuffer bank, (page 0..5) → Unit
    // cheaper partial update of 8 rows

    // LCD drive: contrast (VOP) first, bias second.
    lcd.setContrast(70) // set LCD voltage VOP, (value 0..90) → Unit
    // VLCD = 3.06 V + VOP * 0.06 V; 0 switches the generator off
    Thread.sleep(1000)
    lcd.setContrast(60) // set LCD voltage VOP, (value 0..90) → Unit
    lcd.setBias(4) // set bias system, (bias 0..7) → Unit
    // 1/(11 - bias)
    Thread.sleep(1000)
    lcd.setBias(3) // set bias system, (bias 0..7) → Unit
    lcd.setTempCoefficient(2) // set VLCD temperature coefficient, (tc 0..3) → Unit
    // about 1, 9, 17, 24 mV/K
    lcd.setTempCoefficient(0) // set VLCD temperature coefficient, (tc 0..3) → Unit

    // Display modes.
    lcd.setInvert(true) // invert display, (on) → Unit
    // RAM is unchanged
    Thread.sleep(1000)
    lcd.setInvert(false) // invert display, (on) → Unit
    lcd.setAllOn(true) // force all segments on, (on) → Unit
    // RAM is kept
    Thread.sleep(1000)
    lcd.setAllOn(false) // force all segments on, (on) → Unit
    lcd.setDisplay(false) // display on/off, (on) → Unit
    // off blanks the panel; RAM and settings are kept
    Thread.sleep(1000)
    lcd.setDisplay(true) // display on/off, (on) → Unit

    // Power, maintenance and raw commands.
    lcd.sleep() // enter power-down, () → Unit
    // blanks and zeroes the display RAM, keeps the framebuffer
    Thread.sleep(1000)
    lcd.wake() // leave power-down, () → Unit
    // rewrites the RAM from the framebuffer
    lcd.refresh() // reset and restore the controller, () → Unit
    // hardware reset, every cached setting, the picture
    lcd.sendCommand(0x00) // send raw command bytes, (bytes...) → Unit
    // NOP; leave the basic instruction set selected
    println("pixel read back: " + lit)
    connection.close() // close the connection, () → Unit
}
