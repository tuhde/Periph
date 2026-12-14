///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-java:${periph.version:RELEASE}

import it.uhde.periph.connection.DisplayConnection;
import it.uhde.periph.connection.SysfsOutputPin;
import it.uhde.periph.connection.WireMode;
import it.uhde.periph.chips.display.Ili9488Full;

// ILI9488 complete example: every Full method on a 320 x 480 TFT module.
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RES=GPIO17, BL=GPIO24.

public class Complete {
    public static void main(String[] args) throws Exception {
        var connection = DisplayConnection.hardware(0, 0, 20_000_000, new SysfsOutputPin(25), new SysfsOutputPin(17), null, WireMode.SIMPLEX) // open display connection, (bus, device, speedHz, dc, res, busy=null, wireMode)
                .withBacklight(new SysfsOutputPin(24));                                                     // attach backlight, (pin) → DisplayConnection
        var tft = new Ili9488Full(connection);                                                     // construct driver, (connection, rotation=0, mirrorX=true, invert=false, bgr=true) → Ili9488Full
        System.out.println(tft.width() + " x " + tft.height());                                             // logical size, () → int
        tft.fill(Ili9488Full.BLACK);                                                                         // fill screen, (color) → void
        tft.fillRect(10, 10, 60, 40, Ili9488Full.RED);                                                       // fill rectangle, (x, y, w, h, color) → void
                                                                                                            // clipped to the screen; fully off screen sends nothing
        tft.drawPixel(5, 5, Ili9488Full.WHITE);                                                              // set one pixel, (x, y, color) → void
        tft.drawHLine(0, 60, 320, Ili9488Full.YELLOW);                                                       // horizontal line, (x, y, length, color) → void
        tft.drawVLine(160, 0, 480, Ili9488Full.CYAN);                                                        // vertical line, (x, y, length, color) → void
        tft.drawLine(0, 0, 319, 479, Ili9488Full.GREEN);                                                     // line, (x0, y0, x1, y1, color) → void
                                                                                                            // Bresenham, straight runs are sent as one window
        tft.drawRect(80, 80, 80, 60, Ili9488Full.MAGENTA, false);                                            // rectangle, (x, y, w, h, color, fill) → void
        tft.drawRect(90, 90, 60, 40, Ili9488Full.color565(255, 128, 0), true);                               // filled rectangle, (x, y, w, h, color, fill) → void
                                                                                                            // color565 packs (r, g, b) → RGB565
        var sprite = new short[256];
        for (int i = 0; i < 256; i++) sprite[i] = (short) (((i / 16 + i % 16) & 1) != 0 ? Ili9488Full.WHITE : Ili9488Full.BLUE);
        tft.blit(20, 200, 16, 16, sprite);                                                                  // copy bitmap, (x, y, w, h, pixels) → void
                                                                                                            // also takes big-endian bytes
        var row = new short[120];
        for (int x = 0; x < 120; x++) row[x] = (short) Ili9488Full.color565(x * 2, x * 2, x * 2);
        tft.beginPixels(60, 240, 120, 16);                                                                  // open memory write, (x, y, w, h) → void
                                                                                                            // window must lie inside the screen
        for (int i = 0; i < 15; i++) tft.writePixels(row);                                                     // append pixels, (pixels) → void
        tft.writePixels(new byte[240]);                                                                     // append pixels, (data) → void
        tft.endPixels();                                                                                    // close memory write, () → void
        Thread.sleep(2000);

        tft.setRotation(1);                                                                                 // orientation, (rotation 0..3) → void
                                                                                                            // MADCTL; the screen is not redrawn
        tft.fillRect(0, 0, 40, 20, Ili9488Full.RED);                                                         // fill rectangle, (x, y, w, h, color) → void
        tft.setRotation(0);                                                                                 // orientation, (rotation 0..3) → void
        tft.setColorOrder(false);                                                                           // colour order, (bgr) → void
        Thread.sleep(1000);
        tft.setColorOrder(true);                                                                            // colour order, (bgr) → void
        tft.setInversion(true);                                                                             // inversion, (on) → void
        Thread.sleep(1000);
        tft.setInversion(false);                                                                            // inversion, (on) → void

        tft.setScrollArea(20, 20);                                                                          // scroll areas, (top, bottom) → void
                                                                                                            // fixed rows at top and bottom; rotation 0 only
        for (int offset = 0; offset <= 440; offset += 4) {
            tft.scroll(offset);                                                                             // scroll, (offset) → void
            Thread.sleep(10);
        }
        tft.scrollOff();                                                                                    // leave scroll mode, () → void
        tft.setPartialArea(120, 359);                                                                        // partial area, (firstRow, lastRow) → void
        Thread.sleep(1000);
        tft.partialOff();                                                                                   // normal mode, () → void
        tft.setIdle(true);                                                                                  // idle mode (8 colours), (on) → void
        Thread.sleep(1000);
        tft.setIdle(false);                                                                                 // idle mode (8 colours), (on) → void
        tft.setTearing(true, false);                                                                        // TE output, (on, hblank) → void
        tft.setTearing(false, false);                                                                       // TE output, (on, hblank) → void
        try {
            tft.setGammaCurve(1);                                                                   // gamma curve, (curve) → void
        } catch (IllegalArgumentException e) { // not supported: the ILI9488 has no gamma curves
            System.out.println(e.getMessage());
        }
        tft.setBrightness(128);                                                                     // display brightness, (value 0..255) → void
        tft.setContentAdaptive(1);                                                                  // adaptive brightness, (mode 0..3) → void
        tft.setFrameRate(10, 0, 17);                                                                // frame rate 60.76 Hz, (frs=10, diva=0, rtna=17) → void
        tft.setDotInversion(2);                                                                     // drive inversion, (dots 0, 1, 2) → void
        tft.setPowerControl(23, 21, 1);                                                             // power control, (vrh1 1..31, vrh2 1..31, bt 0, 1, 3..7) → void
        tft.setVcom(18);                                                                            // VCOM level, (vcm 0..128) → void
        var positive = new byte[] {0x00, 0x03, 0x09, 0x08, 0x16, 0x0A, 0x3F, 0x78, 0x4C, 0x09, 0x0A, 0x08, 0x16, 0x1A, 0x0F};
        var negative = new byte[] {0x00, 0x16, 0x19, 0x03, 0x0F, 0x05, 0x32, 0x45, 0x46, 0x04, 0x0E, 0x0D, 0x35, 0x37, 0x0F};
        tft.setGammaTable(positive, negative);                                                      // gamma tables, (positive 15 B, negative 15 B) → void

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
