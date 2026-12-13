///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.DisplayConnection;
import it.uhde.periph.connection.SysfsOutputPin;
import it.uhde.periph.connection.WireMode;
import it.uhde.periph.chips.display.St7789Full;

// ST7789 demo: test card and motion on a 240 x 240 panel.
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RES=GPIO17, BL=GPIO24.
// Colour bars, ramps and a one-pixel frame show whether colours and offsets are right; then partial
// redraw, hardware scrolling and all four rotations.

public class Demo {
    static final int WIDTH = 240;   // other panels work unchanged
    static final int HEIGHT = 240;

    /** White one-pixel frame and both diagonals; a shifted picture means wrong offsets. */
    static void frame(St7789Full tft) throws Exception {
        int w = tft.width(), h = tft.height();
        tft.drawRect(0, 0, w, h, St7789Full.WHITE, false);                                                  // rectangle outline, (x, y, w, h, color, fill) → void
        tft.drawLine(0, 0, w - 1, h - 1, St7789Full.WHITE);                                                 // line, (x0, y0, x1, y1, color) → void
        tft.drawLine(0, h - 1, w - 1, 0, St7789Full.WHITE);                                                 // line, (x0, y0, x1, y1, color) → void
    }

    public static void main(String[] args) throws Exception {
        var connection = DisplayConnection.hardware(0, 0, 32_000_000, new SysfsOutputPin(25), new SysfsOutputPin(17), null, WireMode.SIMPLEX) // open display connection, (bus, device, speedHz, dc, res, busy=null, wireMode)
                .withBacklight(new SysfsOutputPin(24));                                                     // attach backlight, (pin) → DisplayConnection
        var tft = new St7789Full(connection, WIDTH, HEIGHT);                                                // construct driver, (connection, width, height) → St7789Full
        int width = tft.width(), height = tft.height();

        long start = System.nanoTime();
        tft.fill(St7789Full.BLACK);                                                                         // fill screen, (color) → void
        System.out.println("full-screen fill: " + (System.nanoTime() - start) / 1_000_000 + " ms");

        // Eight vertical colour bars in the top half
        int bar = width / 8;
        int[] colors = {St7789Full.WHITE, St7789Full.YELLOW, St7789Full.CYAN, St7789Full.GREEN,
                        St7789Full.MAGENTA, St7789Full.RED, St7789Full.BLUE, St7789Full.BLACK};
        for (int i = 0; i < 8; i++) {
            tft.fillRect(i * bar, 0, bar, height / 2, colors[i]);                                           // fill rectangle, (x, y, w, h, color) → void
        }

        // Red, green, blue and gray ramps in the bottom half, streamed from a one-row buffer
        int rampHeight = height / 8;
        var row = new short[width];
        int[][] masks = {{1, 0, 0}, {0, 1, 0}, {0, 0, 1}, {1, 1, 1}};
        for (int band = 0; band < 4; band++) {
            for (int x = 0; x < width; x++) {
                int level = x * 255 / (width - 1);
                row[x] = (short) St7789Full.color565(level * masks[band][0], level * masks[band][1], level * masks[band][2]);
            }
            tft.beginPixels(0, height / 2 + band * rampHeight, width, rampHeight);                          // open memory write, (x, y, w, h) → void
            for (int i = 0; i < rampHeight; i++) tft.writePixels(row);                                      // append pixels, (pixels) → void
            tft.endPixels();                                                                                // close memory write, () → void
        }
        frame(tft);
        Thread.sleep(2000);

        // Bouncing 32 x 32 square: only its old position is erased
        int size = 32;
        int x = 1, y = 1, dx = 3, dy = 2;
        for (int i = 0; i < 200; i++) {
            int oldX = x, oldY = y;
            if (x + dx < 0 || x + dx > width - size) dx = -dx;
            if (y + dy < 0 || y + dy > height - size) dy = -dy;
            x += dx;
            y += dy;
            tft.fillRect(oldX, oldY, size, size, St7789Full.BLACK);                                         // fill rectangle, (x, y, w, h, color) → void
            tft.fillRect(x, y, size, size, St7789Full.YELLOW);                                              // fill rectangle, (x, y, w, h, color) → void
            Thread.sleep(10);
        }

        // Scroll the whole picture once around in hardware
        tft.setScrollArea(0, 0);                                                                            // scroll areas, (top, bottom) → void
        for (int offset = 0; offset <= height; offset++) {
            tft.scroll(offset);                                                                             // scroll, (offset) → void
            Thread.sleep(8);
        }
        tft.scrollOff();                                                                                    // leave scroll mode, () → void

        // All four orientations, each with the frame and a corner mark at the logical origin
        for (int rotation = 0; rotation < 4; rotation++) {
            tft.setRotation(rotation);                                                                      // orientation, (rotation 0..3) → void
            tft.fill(St7789Full.BLACK);                                                                     // fill screen, (color) → void
            frame(tft);
            tft.fillRect(4, 4, 24, 12, St7789Full.RED);                                                     // fill rectangle, (x, y, w, h, color) → void
            Thread.sleep(1500);
        }

        tft.sleep();                                                                                        // sleep, () → void
        connection.close();
    }
}
