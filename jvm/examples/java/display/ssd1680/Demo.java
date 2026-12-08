///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.DisplayConnection;
import it.uhde.periph.connection.PollingInputPin;
import it.uhde.periph.connection.SysfsOutputPin;
import it.uhde.periph.connection.WireMode;
import it.uhde.periph.chips.display.SSD1680Minimal;
import it.uhde.periph.chips.display.SSD1680Full;

// SSD1680 demo example: Waveshare 2.7inch e-Paper (B) V2 (176 x 264) on a Raspberry Pi.
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17, BUSY=GPIO24.
// CS# is framed by the kernel spidev driver, so it is released between a command and its data.
// Each refresh blocks for several seconds.

public class Demo {
    public static void main(String[] args) throws Exception {
        var dc = new SysfsOutputPin(25);                                                         // create D/C# pin, (gpio=25) → OutputPin
        var res = new SysfsOutputPin(17);                                                        // create RES# pin, (gpio=17) → OutputPin
        var busy = new PollingInputPin("/dev/gpiochip0", 24);                                    // create BUSY pin, (chip, line=24) → InputPin
        var connection = DisplayConnection.hardware(0, 0, 4000000, dc, res, busy, WireMode.SIMPLEX)
            .withResetTiming(10000, 10);                                                         // open display connection, (bus, device, speedHz, dc, res, busy, wireMode), reset (pulseUs µs, settleMs ms)
        var epd = new SSD1680Full(connection, 176, 264, 30000L);                                 // construct driver, (connection, width=176, height=296, busyTimeoutMs=30000 ms) → SSD1680Full

        // --- Compose the status card in the framebuffer ---
        // White page with a one-pixel black border and a red header bar across the top 30 rows.
        epd.clear(SSD1680Minimal.WHITE);                                                         // fill framebuffer, (color=WHITE) → void
        epd.drawRect(0, 0, 176, 264, SSD1680Minimal.BLACK, false);                               // draw rectangle, (x, y, w, h, color, fill) → void
        epd.drawRect(0, 0, 176, 30, SSD1680Minimal.RED, true);                                   // draw rectangle, (x, y, w, h, color, fill) → void

        // --- Bar chart of six values ---
        // Axes first, then one filled bar per value.
        epd.drawLine(12, 240, 164, 240, SSD1680Minimal.BLACK);                                   // draw line, (x0, y0, x1, y1, color) → void
        epd.drawLine(12, 50, 12, 240, SSD1680Minimal.BLACK);                                     // draw line, (x0, y0, x1, y1, color) → void
        int[] values = {60, 110, 80, 170, 140, 95};
        for (int i = 0; i < values.length; i++) {
            epd.drawRect(20 + i * 24, 240 - values[i], 16, values[i], SSD1680Minimal.BLACK, true); // draw rectangle, (x, y, w, h, color, fill) → void
        }

        // --- First full update ---
        // show() writes both RAM planes and blocks until BUSY goes low again.
        long start = System.currentTimeMillis();
        epd.show();                                                                              // refresh panel, () → void
        System.out.println("show took " + (System.currentTimeMillis() - start) + " ms");

        // --- Change one bar and rewrite only its columns ---
        // showRegion() sends only that window to RAM; the waveform is still a full one,
        // so the whole panel flashes.
        epd.drawRect(68, 50, 16, 190, SSD1680Minimal.WHITE, true);                               // draw rectangle, (x, y, w, h, color, fill) → void
        epd.drawRect(68, 200, 16, 40, SSD1680Minimal.BLACK, true);                               // draw rectangle, (x, y, w, h, color, fill) → void
        start = System.currentTimeMillis();
        epd.showRegion(68, 50, 16, 190);                                                         // write a RAM window and refresh, (x, y, w, h) → void
        System.out.println("showRegion took " + (System.currentTimeMillis() - start) + " ms");
        start = System.currentTimeMillis();
        epd.waitBusy();                                                                          // wait for BUSY low, (timeoutMs=30000 ms) → void
        System.out.println("BUSY wait took " + (System.currentTimeMillis() - start) + " ms");

        // --- Keep the image, power down ---
        // The picture stays without power; deep sleep stops the controller drawing current.
        epd.sleep(true);                                                                         // enter deep sleep, (retainRam) → void
        connection.close();
    }
}
