///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.DisplayConnection;
import it.uhde.periph.connection.SysfsOutputPin;
import it.uhde.periph.connection.WireMode;
import it.uhde.periph.chips.display.Ssd1351Minimal;
import it.uhde.periph.chips.display.Ssd1351Full;

// SSD1351 demo example: Waveshare 1.5inch RGB OLED on a Raspberry Pi.
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17 (no BUSY line).
// Demo: a colour test card — colour bars, gray and RGB ramps, a master contrast fade, two inverse flashes and a scroll.

public class Demo {
    public static void main(String[] args) throws Exception {
        var dc = new SysfsOutputPin(25);                                                                    // create D/C# pin, (gpio=25) → OutputPin
        var res = new SysfsOutputPin(17);                                                                   // create RES# pin, (gpio=17) → OutputPin
        var connection = DisplayConnection.hardware(0, 0, 8000000, dc, res, null, WireMode.SIMPLEX);        // open display connection, (bus, device, speedHz, dc, res, busy=null, wireMode)
        var oled = new Ssd1351Full(connection, 128, 128, 0x44);                                             // construct driver, (connection, width, height, remap) → Ssd1351Full

        // --- Draw the test card into the framebuffer ---
        // Eight 16-pixel colour bars in the top half, a 128-step gray ramp and a 64-step red/green/blue
        // ramp in the bottom half show that all channels and the 5-6-5 depth work; the one-pixel frame
        // shows that the whole 128 x 128 area is addressed.
        var bars = new int[] {Ssd1351Minimal.WHITE, Ssd1351Minimal.YELLOW, Ssd1351Minimal.CYAN, Ssd1351Minimal.GREEN, Ssd1351Minimal.MAGENTA, Ssd1351Minimal.RED, Ssd1351Minimal.BLUE, Ssd1351Minimal.BLACK};
        oled.clear(Ssd1351Minimal.BLACK);                                                                   // fill framebuffer, (color)
        for (int x = 0; x < 128; x++) {
            oled.drawRect(x, 1, 1, 62, bars[x / 16], true);                                                 // draw rectangle, (x, y, w, h, color, fill)
            int g = x * 255 / 127;
            oled.drawRect(x, 66, 1, 20, Ssd1351Minimal.rgb(g, g, g), true);                                 // draw rectangle, (x, y, w, h, color, fill)
        }
        for (int x = 0; x < 64; x++) {
            int v = x * 255 / 63;
            oled.drawRect(2 * x, 88, 2, 12, Ssd1351Minimal.rgb(v, 0, 0), true);                             // draw rectangle, (x, y, w, h, color, fill)
            oled.drawRect(2 * x, 100, 2, 12, Ssd1351Minimal.rgb(0, v, 0), true);                            // draw rectangle, (x, y, w, h, color, fill)
            oled.drawRect(2 * x, 112, 2, 14, Ssd1351Minimal.rgb(0, 0, v), true);                            // draw rectangle, (x, y, w, h, color, fill)
        }
        oled.drawRect(0, 0, 128, 128, Ssd1351Minimal.WHITE, false);                                         // draw rectangle, (x, y, w, h, color, fill)
        oled.drawLine(0, 0, 127, 127, Ssd1351Minimal.WHITE);                                                // software line, (x0, y0, x1, y1, color)

        // --- Send it once and time the transfer ---
        long t0 = System.nanoTime();
        oled.show();                                                                                        // send framebuffer, () → void
        System.out.println("show() took " + (System.nanoTime() - t0) / 1_000_000 + " ms");
        Thread.sleep(2000);

        // --- Fade the master contrast down and back up ---
        for (int i = 0; i < 32; i++) {
            int n = i < 16 ? 16 - i : i - 15;
            oled.setMasterContrast(n);                                                                      // master contrast, (n 1..16) n/16
            Thread.sleep(80);
        }

        // --- Flash the inverse mode twice ---
        for (int i = 0; i < 2; i++) {
            oled.setDisplayMode(Ssd1351Full.MODE_INVERSE);                                                  // display mode, (mode)
            Thread.sleep(400);
            oled.setDisplayMode(Ssd1351Full.MODE_NORMAL);                                                   // display mode, (mode)
            Thread.sleep(400);
        }

        // --- Scroll the test card ---
        // The chip scrolls its own RAM; stopping it rewrites the RAM from the framebuffer.
        oled.scrollHorizontal(true, 1, 0, 128, 1);                                                          // scroll setup, (right, columns, startRow, rows, interval 1..3)
        oled.scrollStart();                                                                                 // start scrolling, ()
        Thread.sleep(5000);
        oled.scrollStop();                                                                                  // stop scrolling and redraw RAM, ()
        Thread.sleep(1000);

        // --- Power down ---
        oled.sleep(false);                                                                                  // sleep, (deep)
        connection.close();
    }
}
