///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-kotlin:${periph.version:RELEASE}

import it.uhde.periph.connection.DisplayConnection
import it.uhde.periph.connection.SysfsOutputPin
import it.uhde.periph.connection.WireMode
import it.uhde.periph.chips.display.Gc9a01Full
import it.uhde.periph.chips.display.MipiTftMinimal

// GC9A01 demo: analogue gauge on the round 240 x 240 panel.
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RES=GPIO17, BL=GPIO24.
// Three colour bands, tick marks every 6 degrees and a needle that sweeps over 270 degrees, erasing only
// its old line. The L mark belongs left of the top centre (on the right means a wrong mirrorX). The face
// is redrawn in all four rotations.

// sin(0), sin(3), ... sin(90 degrees), scaled by 1000
val SIN = intArrayOf(0, 52, 105, 156, 208, 259, 309, 358, 407, 454, 500, 545, 588, 629, 669, 707,
    743, 777, 809, 839, 866, 891, 914, 934, 951, 966, 978, 988, 995, 999, 1000)

/** 1000 * sin(deg) for multiples of 3 degrees. */
fun sin1000(deg: Int): Int {
    var d = deg % 360
    var sign = 1
    if (d >= 180) {
        d -= 180
        sign = -1
    }
    if (d > 90) d = 180 - d
    return sign * SIN[d / 3]
}

/** Screen position [radius] pixels from the centre, clockwise from 12 o'clock. */
fun point(deg: Int, radius: Int) = Pair(120 + radius * sin1000(deg) / 1000, 120 - radius * sin1000(deg + 90) / 1000)

/** Filled circle around the centre, one rectangle per row. */
fun disc(tft: Gc9a01Full, radius: Int, color: Int) {
    var x = radius
    for (dy in 0..radius) {
        while (x * x + dy * dy > radius * radius) x--
        tft.fillRect(120 - x, 120 - dy, 2 * x + 1, 1, color)                                                // fill rectangle, (x, y, w, h, color) → Unit
        tft.fillRect(120 - x, 120 + dy, 2 * x + 1, 1, color)                                                // fill rectangle, (x, y, w, h, color) → Unit
    }
}

/** Colour bands, ticks and the L mark. */
fun face(tft: Gc9a01Full) {
    disc(tft, 119, MipiTftMinimal.RED)
    disc(tft, 112, MipiTftMinimal.YELLOW)
    disc(tft, 105, MipiTftMinimal.GREEN)
    disc(tft, 98, MipiTftMinimal.BLACK)
    for (deg in 0 until 360 step 6) {
        val (x0, y0) = point(deg, if (deg % 30 == 0) 82 else 90)
        val (x1, y1) = point(deg, 96)
        tft.drawLine(x0, y0, x1, y1, MipiTftMinimal.WHITE)                                                  // line, (x0, y0, x1, y1, color) → Unit
    }
    tft.fillRect(92, 44, 4, 20, MipiTftMinimal.CYAN)                                                        // fill rectangle, (x, y, w, h, color) → Unit
    tft.fillRect(92, 60, 12, 4, MipiTftMinimal.CYAN)                                                        // fill rectangle, (x, y, w, h, color) → Unit
}

fun main() {
    val connection = DisplayConnection.hardware(0, 0, 10_000_000, SysfsOutputPin(25), SysfsOutputPin(17), null, WireMode.SIMPLEX) // open display connection, (bus, device, speedHz, dc, res, busy=null, wireMode)
        .withBacklight(SysfsOutputPin(24))                                                                  // attach backlight, (pin) → DisplayConnection
    val tft = Gc9a01Full(connection)                                                         // construct driver, (connection, rotation=0, mirrorX=true, invert=true, bgr=true) → Gc9a01Full

    val start = System.nanoTime()
    tft.fill(MipiTftMinimal.BLACK)                                                                          // fill screen, (color) → Unit
    println("full-screen fill: ${(System.nanoTime() - start) / 1_000_000} ms")

    for (rotation in 0..3) {
        tft.setRotation(rotation)                                                                           // orientation, (rotation 0..3) → Unit
        face(tft)
        var old = Pair(120, 120)
        // 0 % is at -135 degrees from 12 o'clock, 100 % at +135 degrees
        for (i in 0..180) {
            val p = point(225 + 3 * (if (i <= 90) i else 180 - i), 54)
            tft.drawLine(120, 120, old.first, old.second, MipiTftMinimal.BLACK)                             // line, (x0, y0, x1, y1, color) → Unit
            tft.drawLine(120, 120, p.first, p.second, MipiTftMinimal.WHITE)                                 // line, (x0, y0, x1, y1, color) → Unit
            old = p
            disc(tft, 6, MipiTftMinimal.RED)
            Thread.sleep(10)
        }
        Thread.sleep(1000)
    }

    tft.sleep()                                                                                             // sleep, () → Unit
    connection.close()
}
