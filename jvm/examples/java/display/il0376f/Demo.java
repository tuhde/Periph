///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.DisplayConnection;
import it.uhde.periph.connection.PollingInputPin;
import it.uhde.periph.connection.SysfsOutputPin;
import it.uhde.periph.connection.WireMode;
import it.uhde.periph.chips.display.Il0376fFull;

// IL0376F demo example: 200 x 300 B/W/R e-paper panel on a Raspberry Pi.
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17, BUSY=GPIO24.
// Draws a status card and prints the refresh time (the number the spec's Timing Constraints
// are missing).

public class Demo {
    public static void main(String[] args) throws Exception {
        var dc = new SysfsOutputPin(25);                                                         // create D/C# pin, (gpio=25) → OutputPin
        var res = new SysfsOutputPin(17);                                                        // create RES# pin, (gpio=17) → OutputPin
        var busy = new PollingInputPin("/dev/gpiochip0", 24);                                    // create BUSY_N pin, (chip, line=24) → InputPin
        var connection = DisplayConnection.hardware(0, 0, 4000000, dc, res, busy, WireMode.SIMPLEX); // open display connection, (bus, device, speedHz, dc, res, busy, wireMode)
        // Placeholder waveform: all zero does not drive the panel. Replace it with the module vendor's
        // 120-byte LUT set (eight 15-byte tables for commands 0x20..0x27).
        byte[] waveform = new byte[120];                                                         // placeholder LUTs, 8 x 15 bytes → byte[]
        var epd = new Il0376fFull(connection, waveform);                                                // construct driver, (connection, waveform) → Il0376fFull

        // --- Compose the status card in the framebuffer ---
        // White page, a one-pixel black border inset by 4 px (a frame on the very edge is
        // hidden by the panel bezel) and a filled black header bar across the top 40 rows.
        epd.clear(Il0376fFull.WHITE);                                                            // fill framebuffer, (color=WHITE) → void
        epd.drawRect(4, 4, 192, 292, Il0376fFull.BLACK, false);                                  // draw rectangle, (x, y, w, h, color, fill) → void
        epd.drawRect(5, 5, 190, 40, Il0376fFull.BLACK, true);                                      // draw rectangle, (x, y, w, h, color, fill) → void

        // --- Bar chart of eight readings ---
        // Axes first, then one filled bar per value; the tallest bar is an outline to flag the peak.
        epd.drawLine(20, 270, 190, 270, Il0376fFull.BLACK);                                      // draw line, (x0, y0, x1, y1, color) → void
        epd.drawLine(20, 70, 20, 270, Il0376fFull.BLACK);                                        // draw line, (x0, y0, x1, y1, color) → void
        int[] values = {30, 55, 80, 45, 120, 90, 60, 100};
        int peak = 0;
        for (int v : values) peak = Math.max(peak, v);
        for (int i = 0; i < values.length; i++) {
            epd.drawRect(28 + i * 20, 270 - values[i], 14, values[i], Il0376fFull.BLACK, values[i] != peak); // draw rectangle, (x, y, w, h, color, fill) → void
        }

        // --- Refresh and time it ---
        // show() blocks for the whole DTM1/DTM2/PON/DRF/POF sequence.
        long start = System.nanoTime();
        epd.show();                                                                              // refresh panel, () → void
        System.out.println("refresh took " + (System.nanoTime() - start) / 1e9 + " s");

        // --- Save the image and power down ---
        // The panel keeps the picture without power; powering off stops the controller drawing current.
        epd.sleep();                                                                             // power off the controller, () → void
        connection.close();
    }
}
