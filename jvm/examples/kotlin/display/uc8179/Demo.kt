///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2

import it.uhde.periph.connection.DisplayConnection
import it.uhde.periph.connection.PollingInputPin
import it.uhde.periph.connection.SysfsOutputPin
import it.uhde.periph.connection.WireMode
import it.uhde.periph.chips.display.Uc8179Full
import it.uhde.periph.chips.display.Uc8179Minimal

// UC8179 demo example: 800 x 600 B/W/R e-paper panel on a Raspberry Pi.
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17, BUSY=GPIO24.
// Draws a status card and prints the refresh time (the number the spec's Timing Constraints
// are missing).

fun main() {
    val dc = SysfsOutputPin(25)                                                                  // create D/C# pin, (gpio=25) → OutputPin
    val res = SysfsOutputPin(17)                                                                 // create RES# pin, (gpio=17) → OutputPin
    val busy = PollingInputPin("/dev/gpiochip0", 24)                                             // create BUSY_N pin, (chip, line=24) → InputPin
    val connection = DisplayConnection.hardware(0, 0, 4000000, dc, res, busy, WireMode.SIMPLEX)  // open display connection, (bus, device, speedHz, dc, res, busy, wireMode)
    val epd = Uc8179Full(connection)                                                            // construct driver, (connection) → Uc8179Full

    // --- Compose the status card in the framebuffer ---
    // White page, a one-pixel black border inset by 4 px (a frame on the very edge is
    // hidden by the panel bezel) and a red header bar across the top 80 rows.
    epd.clear(Uc8179Minimal.WHITE)                                                                 // fill framebuffer, (color=WHITE) → void
    epd.drawRect(4, 4, 792, 592, Uc8179Minimal.BLACK, false)                                       // draw rectangle, (x, y, w, h, color, fill) → void
    epd.drawRect(5, 5, 790, 80, Uc8179Minimal.RED, true)                                           // draw rectangle, (x, y, w, h, color, fill) → void

    // --- Bar chart of eight readings ---
    // Axes first, then one filled bar per value; the tallest bar is red to flag the peak.
    epd.drawLine(60, 540, 740, 540, Uc8179Minimal.BLACK)                                           // draw line, (x0, y0, x1, y1, color) → void
    epd.drawLine(60, 140, 60, 540, Uc8179Minimal.BLACK)                                             // draw line, (x0, y0, x1, y1, color) → void
    val values = intArrayOf(60, 110, 160, 90, 240, 180, 120, 200)
    val peak = values.max()
    for (i in values.indices) {
        epd.drawRect(90 + i * 80, 540 - values[i], 28, values[i], if (values[i] == peak) Uc8179Minimal.RED else Uc8179Minimal.BLACK, true) // draw rectangle, (x, y, w, h, color, fill) → void
    }

    // --- Refresh and time it ---
    // show() blocks for the whole DTM1/DTM2/PON/DRF/POF sequence.
    val start = System.nanoTime()
    epd.show()                                                                                   // refresh panel, () → void
    println("refresh took ${(System.nanoTime() - start) / 1e9} s")

    // --- Save the image and power down ---
    // The panel keeps the picture without power; deep sleep stops the controller drawing current.
    epd.sleep()                                                                                  // enter deep sleep, () → void
    connection.close()
}
