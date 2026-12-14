///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-kotlin:${periph.version:RELEASE}

import it.uhde.periph.connection.DisplayConnection
import it.uhde.periph.connection.SysfsOutputPin
import it.uhde.periph.connection.WireMode
import it.uhde.periph.chips.display.UC1701Full

// UC1701 demo example: 102 x 64 monochrome LCD (EA DOGS102) on a Raspberry Pi.
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCK=GPIO11, CS0=GPIO8 (CE0), CD=GPIO25, RST=GPIO17.
// Demo: bouncing ball, contrast sweep, inversion, rotation, scroll and power save.

fun main() {
    val connection = DisplayConnection.hardware(0, 0, 4_000_000, SysfsOutputPin(25), SysfsOutputPin(17), null, WireMode.SIMPLEX) // open display connection, (bus, device, speedHz, dc, res, busy=null, wireMode)
    val lcd = UC1701Full(connection) // construct driver, (connection) → UC1701Full
                                     // width 102, height 64, column offset 30, bias 9, ratio 7, contrast 16

    // --- Bounce a ball inside a border for 10 s at about 10 frames per second ---
    // LCDs respond slowly, so a higher frame rate would only smear the ball.
    lcd.clear() // clear framebuffer, () → Unit
    lcd.drawRect(0, 0, 102, 64, true, false) // draw rectangle, (x, y, w, h, on, fill) → Unit
    var bx = 20
    var by = 12
    var dx = 3
    var dy = 2
    for (i in 0 until 100) {
        lcd.drawRect(bx, by, 6, 6, false, true) // draw rectangle, (x, y, w, h, on, fill) → Unit
        if (bx + dx < 1 || bx + dx > 95) dx = -dx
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
        lcd.setContrast((16 + offset).coerceIn(0, 37)) // set electronic volume, (value 0..63) → Unit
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
