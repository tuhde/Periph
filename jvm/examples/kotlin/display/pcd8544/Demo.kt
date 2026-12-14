///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-kotlin:${periph.version:RELEASE}

import it.uhde.periph.connection.DisplayConnection
import it.uhde.periph.connection.SysfsOutputPin
import it.uhde.periph.connection.WireMode
import it.uhde.periph.chips.display.PCD8544Full

// PCD8544 demo example: 84 x 48 Nokia 5110 LCD module on a Raspberry Pi.
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CE=GPIO8 (CE0), DC=GPIO25, RST=GPIO17.
// Demo: bouncing ball, contrast sweep, inversion and power-down.

fun main() {
    val connection = DisplayConnection.hardware(0, 0, 4_000_000, SysfsOutputPin(25), SysfsOutputPin(17), null, WireMode.SIMPLEX) // open display connection, (bus, device, speedHz, dc, res, busy=null, wireMode)
    val lcd = PCD8544Full(connection) // construct driver, (connection, contrast=60 0..90, bias=3 0..7, tempCoefficient=0 0..3) → PCD8544Full

    // --- Bounce a ball inside a border for 10 s at about 5 frames per second ---
    // This LCD responds slowly, so a higher frame rate would only smear the ball.
    lcd.clear() // clear framebuffer, () → Unit
    lcd.drawRect(0, 0, 84, 48, true, false) // draw rectangle, (x, y, w, h, on, fill) → Unit
    var bx = 10
    var by = 8
    var dx = 3
    var dy = 2
    for (frame in 0 until 50) {
        lcd.drawRect(bx, by, 4, 4, false, true) // draw rectangle, (x, y, w, h, on, fill) → Unit
        if (bx + dx < 1 || bx + dx > 79) dx = -dx
        if (by + dy < 1 || by + dy > 43) dy = -dy
        bx += dx
        by += dy
        lcd.drawRect(bx, by, 4, 4, true, true) // draw rectangle, (x, y, w, h, on, fill) → Unit
        lcd.show() // send framebuffer to the display, () → Unit
        Thread.sleep(200)
    }

    // --- Sweep the contrast 10 steps below to 10 steps above the start value and back ---
    for (i in 0 until 41) {
        val offset = if (i <= 10) -i else if (i <= 30) i - 20 else 40 - i
        lcd.setContrast(Math.max(0, Math.min(90, 60 + offset))) // set LCD voltage VOP, (value 0..90) → Unit
        Thread.sleep(150)
    }

    // --- Invert twice, then power down with a blank RAM ---
    for (i in 0 until 2) {
        lcd.setInvert(true) // invert display, (on) → Unit
        Thread.sleep(400)
        lcd.setInvert(false) // invert display, (on) → Unit
        Thread.sleep(400)
    }
    lcd.sleep() // enter power-down, () → Unit
    connection.close() // close the connection, () → Unit
}
