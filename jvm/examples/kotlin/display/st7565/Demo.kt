///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-kotlin:${periph.version:RELEASE}

import it.uhde.periph.connection.DisplayConnection
import it.uhde.periph.connection.SysfsOutputPin
import it.uhde.periph.connection.WireMode
import it.uhde.periph.chips.display.ST7565Full

// ST7565 demo example: 128 x 64 monochrome LCD (EA DOGM128 or similar) on a Raspberry Pi.
// Wiring: SI=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS1B=GPIO8 (CE0), A0=GPIO25, RSTB=GPIO17.
// Demo: bouncing ball, contrast sweep, inversion, rotation, scroll and power save.

fun main() {
    val connection = DisplayConnection.hardware(0, 0, 4_000_000, SysfsOutputPin(25), SysfsOutputPin(17), null, WireMode.SIMPLEX) // open display connection, (bus, device, speedHz, dc, res, busy=null, wireMode)
    val lcd = ST7565Full(connection) // construct driver, (connection) → ST7565Full
                                     // width 128, height 64, column offset 4, bias 9, ratio 6.5, contrast 22

    // --- Bounce a ball inside a border for 10 s at about 10 frames per second ---
    // LCDs respond slowly, so a higher frame rate would only smear the ball.
    lcd.clear() // clear framebuffer, () → Unit
    lcd.drawRect(0, 0, 128, 64, true, false) // draw rectangle, (x, y, w, h, on, fill) → Unit
    var bx = 20
    var by = 12
    var dx = 3
    var dy = 2
    for (i in 0 until 100) {
        lcd.drawRect(bx, by, 6, 6, false, true) // draw rectangle, (x, y, w, h, on, fill) → Unit
        if (bx + dx < 1 || bx + dx > 121) dx = -dx
        if (by + dy < 1 || by + dy > 57) dy = -dy
        bx += dx
        by += dy
        lcd.drawRect(bx, by, 6, 6, true, true) // draw rectangle, (x, y, w, h, on, fill) → Unit
        lcd.show() // send framebuffer to the display, () → Unit
        Thread.sleep(100)
    }

    // --- Sweep the contrast 16 steps below and above the start value and back ---
    for (i in 0 until 65) {
        val offset = if (i <= 16) -i else if (i <= 48) i - 32 else 64 - i
        lcd.setContrast((22 + offset).coerceIn(0, 63)) // set electronic volume, (value 0..63) → Unit
        Thread.sleep(80)
    }

    // --- Invert twice, rotate by 180° and back ---
    for (i in 0 until 2) {
        lcd.setInvert(true) // invert display, (on) → Unit
        Thread.sleep(400)
        lcd.setInvert(false) // invert display, (on) → Unit
        Thread.sleep(400)
    }
    lcd.setFlip(true, true) // mirror display, (horizontal, vertical) → Unit
    Thread.sleep(1500)
    lcd.setFlip(false, false) // mirror display, (horizontal, vertical) → Unit
    Thread.sleep(1500)

    // --- Hardware scroll, then power save ---
    // The start line moves the picture inside the controller, no data is sent again.
    for (i in 0 until 128) {
        lcd.setStartLine(if (i < 64) i else 127 - i) // scroll the image up, (line 0..63) → Unit
        Thread.sleep(30)
    }
    lcd.sleep() // enter power save, () → Unit
    connection.close() // close the connection, () → Unit
}
