///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-java:${periph.version:RELEASE}

import it.uhde.periph.connection.DisplayConnection;
import it.uhde.periph.connection.SysfsOutputPin;
import it.uhde.periph.connection.WireMode;
import it.uhde.periph.chips.display.Gc9a01Full;

// GC9A01 complete example: every Full method on a round 240 x 240 TFT module.
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RES=GPIO17, BL=GPIO24.

public class Complete {
    public static void main(String[] args) throws Exception {
        var connection = DisplayConnection.hardware(0, 0, 10_000_000, new SysfsOutputPin(25), new SysfsOutputPin(17), null, WireMode.SIMPLEX) // open display connection, (bus, device, speedHz, dc, res, busy=null, wireMode)
                .withBacklight(new SysfsOutputPin(24));                                                     // attach backlight, (pin) → DisplayConnection
        var tft = new Gc9a01Full(connection);                                                     // construct driver, (connection, rotation=0, mirrorX=true, invert=true, bgr=true) → Gc9a01Full
        System.out.println(tft.width() + " x " + tft.height());                                             // logical size, () → int
        tft.fill(Gc9a01Full.BLACK);                                                                         // fill screen, (color) → void
        tft.fillRect(60, 40, 60, 40, Gc9a01Full.RED);                                                       // fill rectangle, (x, y, w, h, color) → void
                                                                                                            // clipped to the screen; fully off screen sends nothing
        tft.drawPixel(120, 30, Gc9a01Full.WHITE);                                                              // set one pixel, (x, y, color) → void
        tft.drawHLine(20, 90, 200, Gc9a01Full.YELLOW);                                                       // horizontal line, (x, y, length, color) → void
        tft.drawVLine(120, 20, 200, Gc9a01Full.CYAN);                                                        // vertical line, (x, y, length, color) → void
        tft.drawLine(40, 40, 199, 199, Gc9a01Full.GREEN);                                                     // line, (x0, y0, x1, y1, color) → void
                                                                                                            // Bresenham, straight runs are sent as one window
        tft.drawRect(80, 80, 80, 60, Gc9a01Full.MAGENTA, false);                                            // rectangle, (x, y, w, h, color, fill) → void
        tft.drawRect(90, 90, 60, 40, Gc9a01Full.color565(255, 128, 0), true);                               // filled rectangle, (x, y, w, h, color, fill) → void
                                                                                                            // color565 packs (r, g, b) → RGB565
        var sprite = new short[256];
        for (int i = 0; i < 256; i++) sprite[i] = (short) (((i / 16 + i % 16) & 1) != 0 ? Gc9a01Full.WHITE : Gc9a01Full.BLUE);
        tft.blit(60, 170, 16, 16, sprite);                                                                  // copy bitmap, (x, y, w, h, pixels) → void
                                                                                                            // also takes big-endian bytes
        var row = new short[120];
        for (int x = 0; x < 120; x++) row[x] = (short) Gc9a01Full.color565(x * 2, x * 2, x * 2);
        tft.beginPixels(60, 190, 120, 16);                                                                  // open memory write, (x, y, w, h) → void
                                                                                                            // window must lie inside the screen
        for (int i = 0; i < 15; i++) tft.writePixels(row);                                                     // append pixels, (pixels) → void
        tft.writePixels(new byte[240]);                                                                     // append pixels, (data) → void
        tft.endPixels();                                                                                    // close memory write, () → void
        Thread.sleep(2000);

        tft.setRotation(1);                                                                                 // orientation, (rotation 0..3) → void
                                                                                                            // MADCTL; the screen is not redrawn
        tft.fillRect(0, 0, 40, 20, Gc9a01Full.RED);                                                         // fill rectangle, (x, y, w, h, color) → void
        tft.setRotation(0);                                                                                 // orientation, (rotation 0..3) → void
        tft.setColorOrder(false);                                                                           // colour order, (bgr) → void
        Thread.sleep(1000);
        tft.setColorOrder(true);                                                                            // colour order, (bgr) → void
        tft.setInversion(false);                                                                             // inversion, (on) → void
        Thread.sleep(1000);
        tft.setInversion(true);                                                                            // inversion, (on) → void

        tft.setScrollArea(20, 20);                                                                          // scroll areas, (top, bottom) → void
                                                                                                            // fixed rows at top and bottom; rotation 0 only
        for (int offset = 0; offset <= 200; offset += 4) {
            tft.scroll(offset);                                                                             // scroll, (offset) → void
            Thread.sleep(10);
        }
        tft.scrollOff();                                                                                    // leave scroll mode, () → void
        tft.setPartialArea(60, 179);                                                                        // partial area, (firstRow, lastRow) → void
        Thread.sleep(1000);
        tft.partialOff();                                                                                   // normal mode, () → void
        tft.setIdle(true);                                                                                  // idle mode (8 colours), (on) → void
        Thread.sleep(1000);
        tft.setIdle(false);                                                                                 // idle mode (8 colours), (on) → void
        tft.setTearing(true, false);                                                                        // TE output, (on, hblank) → void
        tft.setTearing(false, false);                                                                       // TE output, (on, hblank) → void
        try {
            tft.setGammaCurve(1);                                                                           // gamma curve, (curve) → void
        } catch (IllegalArgumentException e) { // not supported: the GC9A01 has no gamma curves
            System.out.println(e.getMessage());
        }

        tft.setBrightness(128);                                                                             // display brightness, (value 0..255) → void
                                                                                                            // only visible if the backlight is driven from LEDPWM
        tft.setDotInversion(2);                                                                             // drive inversion, (dots 0, 1, 2, 4, 8) → void
        tft.setDotInversion(4);                                                                             // drive inversion, (dots 0, 1, 2, 4, 8) → void
        tft.setPowerControl(19, 19, 34);                                                                    // grayscale voltages, (vreg1a 0..127, vreg1b 0..127, vrh 0..63) → void
        byte[] positive = {0x45, 0x09, 0x08, 0x08, 0x26, 0x2A, 0x43, 0x70, 0x72, 0x36, 0x37, 0x6F};
        byte[] negative = {0x45, 0x09, 0x08, 0x08, 0x26, 0x2A, 0x43, 0x70, 0x72, 0x36, 0x37, 0x6F};
        tft.setGammaTable(positive, negative);                                                              // gamma tables, (positive 12 B, negative 12 B) → void

        try {
            System.out.println(java.util.Arrays.toString(tft.readId()));                                  // read ID bytes, () → int[3]
        } catch (UnsupportedOperationException e) {
            System.out.println("readId needs a half-duplex wire mode");
        }

        tft.displayOff();                                                                                   // blank display, () → void
        tft.displayOn();                                                                                    // show display, () → void
        tft.setBacklight(false);                                                                            // backlight, (on) → void
        tft.setBacklight(true);                                                                             // backlight, (on) → void
        tft.sendCommand(0x13);                                                                              // raw command, (cmd, params...) → void
        tft.sleep();                                                                                        // sleep, () → void
        Thread.sleep(1000);
        tft.wake();                                                                                         // wake, () → void
        connection.close();
    }
}
