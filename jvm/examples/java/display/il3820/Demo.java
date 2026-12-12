///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.DisplayConnection;
import it.uhde.periph.connection.PollingInputPin;
import it.uhde.periph.connection.SysfsOutputPin;
import it.uhde.periph.connection.WireMode;
import it.uhde.periph.chips.display.IL3820Minimal;
import it.uhde.periph.chips.display.IL3820Full;

// IL3820 demo example: IL3820 e-paper panel (128 x 296, believed) on a Raspberry Pi.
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
        var epd = new IL3820Full(connection, 128, 296, 30000L);                                 // construct driver, (connection, width=240, height=320, busyTimeoutMs=30000 ms) → IL3820Full

        // --- Compose the status card in the framebuffer ---
        // White page with a one-pixel black border and a black header bar across the top 30 rows.
        epd.clear(IL3820Minimal.WHITE);                                                         // fill framebuffer, (color=WHITE) → void
        epd.drawRect(0, 0, 128, 296, IL3820Minimal.BLACK, false);                               // draw rectangle, (x, y, w, h, color, fill) → void
        epd.drawRect(0, 0, 128, 30, IL3820Minimal.BLACK, true);                                   // draw rectangle, (x, y, w, h, color, fill) → void

        // --- Bar chart of six values ---
        // Axes first, then one filled bar per value.
        epd.drawLine(12, 240, 124, 240, IL3820Minimal.BLACK);                                   // draw line, (x0, y0, x1, y1, color) → void
        epd.drawLine(12, 50, 12, 240, IL3820Minimal.BLACK);                                     // draw line, (x0, y0, x1, y1, color) → void
        int[] values = {60, 110, 80, 170, 140, 95};
        for (int i = 0; i < values.length; i++) {
            epd.drawRect(18 + i * 18, 240 - values[i], 10, values[i], IL3820Minimal.BLACK, true); // draw rectangle, (x, y, w, h, color, fill) → void
        }

        // --- First full update ---
        // show() writes the RAM and blocks until BUSY goes low again.
        long start = System.currentTimeMillis();
        epd.show();                                                                              // refresh panel, () → void
        System.out.println("show took " + (System.currentTimeMillis() - start) + " ms");

        // --- Change one bar and rewrite only its columns ---
        // showRegion() sends only that window to RAM; the waveform is still a full one,
        // so the whole panel flashes.
        epd.drawRect(54, 50, 10, 190, IL3820Minimal.WHITE, true);                               // draw rectangle, (x, y, w, h, color, fill) → void
        epd.drawRect(54, 200, 10, 40, IL3820Minimal.BLACK, true);                               // draw rectangle, (x, y, w, h, color, fill) → void
        start = System.currentTimeMillis();
        epd.showRegion(54, 50, 10, 190);                                                         // write a RAM window and refresh, (x, y, w, h) → void
        System.out.println("showRegion took " + (System.currentTimeMillis() - start) + " ms");
        start = System.currentTimeMillis();
        epd.waitBusy();                                                                          // wait for BUSY low, (timeoutMs=30000 ms) → void
        System.out.println("BUSY wait took " + (System.currentTimeMillis() - start) + " ms");

        // --- Keep the image, power down ---
        // The picture stays without power; deep sleep stops the controller drawing current.
        epd.sleep();                                                                         // enter deep sleep (RAM lost), () → void
        connection.close();
    }
}
