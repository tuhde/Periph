///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-java:${periph.version:RELEASE}

import it.uhde.periph.connection.DisplayConnection;
import it.uhde.periph.connection.SysfsOutputPin;
import it.uhde.periph.connection.WireMode;
import it.uhde.periph.chips.display.Gc9a01Full;

// GC9A01 demo: analogue gauge on the round 240 x 240 panel.
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RES=GPIO17, BL=GPIO24.
// Three colour bands, tick marks every 6 degrees and a needle that sweeps over 270 degrees, erasing only
// its old line. The L mark belongs left of the top centre (on the right means a wrong mirrorX). The face
// is redrawn in all four rotations.

public class Demo {

    // sin(0), sin(3), ... sin(90 degrees), scaled by 1000
    static final int[] SIN = {0, 52, 105, 156, 208, 259, 309, 358, 407, 454, 500, 545, 588, 629, 669, 707,
            743, 777, 809, 839, 866, 891, 914, 934, 951, 966, 978, 988, 995, 999, 1000};

    /** 1000 * sin(deg) for multiples of 3 degrees. */
    static int sin1000(int deg) {
        int d = deg % 360, sign = 1;
        if (d >= 180) { d -= 180; sign = -1; }
        if (d > 90) d = 180 - d;
        return sign * SIN[d / 3];
    }

    /** Screen position {@code radius} pixels from the centre, clockwise from 12 o'clock. */
    static int[] point(int deg, int radius) {
        return new int[] {120 + radius * sin1000(deg) / 1000, 120 - radius * sin1000(deg + 90) / 1000};
    }

    /** Filled circle around the centre, one rectangle per row. */
    static void disc(Gc9a01Full tft, int radius, int color) throws Exception {
        int x = radius;
        for (int dy = 0; dy <= radius; dy++) {
            while (x * x + dy * dy > radius * radius) x--;
            tft.fillRect(120 - x, 120 - dy, 2 * x + 1, 1, color);                                           // fill rectangle, (x, y, w, h, color) → void
            tft.fillRect(120 - x, 120 + dy, 2 * x + 1, 1, color);                                           // fill rectangle, (x, y, w, h, color) → void
        }
    }

    /** Colour bands, ticks and the L mark. */
    static void face(Gc9a01Full tft) throws Exception {
        disc(tft, 119, Gc9a01Full.RED);
        disc(tft, 112, Gc9a01Full.YELLOW);
        disc(tft, 105, Gc9a01Full.GREEN);
        disc(tft, 98, Gc9a01Full.BLACK);
        for (int deg = 0; deg < 360; deg += 6) {
            int[] a = point(deg, deg % 30 == 0 ? 82 : 90);
            int[] b = point(deg, 96);
            tft.drawLine(a[0], a[1], b[0], b[1], Gc9a01Full.WHITE);                                         // line, (x0, y0, x1, y1, color) → void
        }
        tft.fillRect(92, 44, 4, 20, Gc9a01Full.CYAN);                                                       // fill rectangle, (x, y, w, h, color) → void
        tft.fillRect(92, 60, 12, 4, Gc9a01Full.CYAN);                                                       // fill rectangle, (x, y, w, h, color) → void
    }

    public static void main(String[] args) throws Exception {
        var connection = DisplayConnection.hardware(0, 0, 10_000_000, new SysfsOutputPin(25), new SysfsOutputPin(17), null, WireMode.SIMPLEX) // open display connection, (bus, device, speedHz, dc, res, busy=null, wireMode)
                .withBacklight(new SysfsOutputPin(24));                                                     // attach backlight, (pin) → DisplayConnection
        var tft = new Gc9a01Full(connection);                                                // construct driver, (connection, rotation=0, mirrorX=true, invert=true, bgr=true) → Gc9a01Full

        long start = System.nanoTime();
        tft.fill(Gc9a01Full.BLACK);                                                                         // fill screen, (color) → void
        System.out.println("full-screen fill: " + (System.nanoTime() - start) / 1_000_000 + " ms");

        for (int rotation = 0; rotation < 4; rotation++) {
            tft.setRotation(rotation);                                                                      // orientation, (rotation 0..3) → void
            face(tft);
            int[] old = {120, 120};
            // 0 % is at -135 degrees from 12 o'clock, 100 % at +135 degrees
            for (int i = 0; i <= 180; i++) {
                int[] p = point(225 + 3 * (i <= 90 ? i : 180 - i), 54);
                tft.drawLine(120, 120, old[0], old[1], Gc9a01Full.BLACK);                                   // line, (x0, y0, x1, y1, color) → void
                tft.drawLine(120, 120, p[0], p[1], Gc9a01Full.WHITE);                                       // line, (x0, y0, x1, y1, color) → void
                old = p;
                disc(tft, 6, Gc9a01Full.RED);
                Thread.sleep(10);
            }
            Thread.sleep(1000);
        }

        tft.sleep();                                                                                        // sleep, () → void
        connection.close();
    }
}
