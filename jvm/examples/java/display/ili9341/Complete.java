///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-java:${periph.version:RELEASE}

import it.uhde.periph.connection.DisplayConnection;
import it.uhde.periph.connection.SysfsOutputPin;
import it.uhde.periph.connection.WireMode;
import it.uhde.periph.chips.display.Ili9341Full;

// ILI9341 complete example: every Full method on a 240 x 320 TFT module.
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RES=GPIO17, BL=GPIO24.

public class Complete {
    public static void main(String[] args) throws Exception {
        var connection = DisplayConnection.hardware(0, 0, 10_000_000, new SysfsOutputPin(25), new SysfsOutputPin(17), null, WireMode.SIMPLEX) // open display connection, (bus, device, speedHz, dc, res, busy=null, wireMode)
                .withBacklight(new SysfsOutputPin(24));                                                     // attach backlight, (pin) → DisplayConnection
        var tft = new Ili9341Full(connection);                                                     // construct driver, (connection, rotation=0, mirrorX=true, invert=false, bgr=true) → Ili9341Full
        System.out.println(tft.width() + " x " + tft.height());                                             // logical size, () → int
        tft.fill(Ili9341Full.BLACK);                                                                         // fill screen, (color) → void
        tft.fillRect(10, 10, 60, 40, Ili9341Full.RED);                                                       // fill rectangle, (x, y, w, h, color) → void
                                                                                                            // clipped to the screen; fully off screen sends nothing
        tft.drawPixel(5, 5, Ili9341Full.WHITE);                                                              // set one pixel, (x, y, color) → void
        tft.drawHLine(0, 60, 240, Ili9341Full.YELLOW);                                                       // horizontal line, (x, y, length, color) → void
        tft.drawVLine(120, 0, 320, Ili9341Full.CYAN);                                                        // vertical line, (x, y, length, color) → void
        tft.drawLine(0, 0, 239, 319, Ili9341Full.GREEN);                                                     // line, (x0, y0, x1, y1, color) → void
                                                                                                            // Bresenham, straight runs are sent as one window
        tft.drawRect(80, 80, 80, 60, Ili9341Full.MAGENTA, false);                                            // rectangle, (x, y, w, h, color, fill) → void
        tft.drawRect(90, 90, 60, 40, Ili9341Full.color565(255, 128, 0), true);                               // filled rectangle, (x, y, w, h, color, fill) → void
                                                                                                            // color565 packs (r, g, b) → RGB565
        var sprite = new short[256];
        for (int i = 0; i < 256; i++) sprite[i] = (short) (((i / 16 + i % 16) & 1) != 0 ? Ili9341Full.WHITE : Ili9341Full.BLUE);
        tft.blit(20, 200, 16, 16, sprite);                                                                  // copy bitmap, (x, y, w, h, pixels) → void
                                                                                                            // also takes big-endian bytes
        var row = new short[120];
        for (int x = 0; x < 120; x++) row[x] = (short) Ili9341Full.color565(x * 2, x * 2, x * 2);
        tft.beginPixels(60, 240, 120, 16);                                                                  // open memory write, (x, y, w, h) → void
                                                                                                            // window must lie inside the screen
        for (int i = 0; i < 15; i++) tft.writePixels(row);                                                     // append pixels, (pixels) → void
        tft.writePixels(new byte[240]);                                                                     // append pixels, (data) → void
        tft.endPixels();                                                                                    // close memory write, () → void
        Thread.sleep(2000);

        tft.setRotation(1);                                                                                 // orientation, (rotation 0..3) → void
                                                                                                            // MADCTL; the screen is not redrawn
        tft.fillRect(0, 0, 40, 20, Ili9341Full.RED);                                                         // fill rectangle, (x, y, w, h, color) → void
        tft.setRotation(0);                                                                                 // orientation, (rotation 0..3) → void
        tft.setColorOrder(false);                                                                           // colour order, (bgr) → void
        Thread.sleep(1000);
        tft.setColorOrder(true);                                                                            // colour order, (bgr) → void
        tft.setInversion(true);                                                                             // inversion, (on) → void
        Thread.sleep(1000);
        tft.setInversion(false);                                                                            // inversion, (on) → void

        tft.setScrollArea(20, 20);                                                                          // scroll areas, (top, bottom) → void
                                                                                                            // fixed rows at top and bottom; rotation 0 only
        for (int offset = 0; offset <= 280; offset += 4) {
            tft.scroll(offset);                                                                             // scroll, (offset) → void
            Thread.sleep(10);
        }
        tft.scrollOff();                                                                                    // leave scroll mode, () → void
        tft.setPartialArea(80, 239);                                                                        // partial area, (firstRow, lastRow) → void
        Thread.sleep(1000);
        tft.partialOff();                                                                                   // normal mode, () → void
        tft.setIdle(true);                                                                                  // idle mode (8 colours), (on) → void
        Thread.sleep(1000);
        tft.setIdle(false);                                                                                 // idle mode (8 colours), (on) → void
        tft.setTearing(true, false);                                                                        // TE output, (on, hblank) → void
        tft.setTearing(false, false);                                                                       // TE output, (on, hblank) → void
        tft.setGammaCurve(2);                                                                               // gamma curve, (curve 1..4) → void
        tft.setGammaCurve(1);                                                                               // gamma curve, (curve 1..4) → void

        tft.setBrightness(128);                                                                             // display brightness, (value 0..255) → void
                                                                                                            // only visible if the backlight is driven from LEDPWM
        tft.setContentAdaptive(1);                                                                          // adaptive brightness, (mode 0..3) → void
        tft.setFrameRate(27, 0);                                                                            // frame rate, (rtna 16..31, diva 0..3) → void
                                                                                                            // 27 = 70 Hz
        tft.setInversionControl(false, true, false);                                                        // drive inversion, (normal, idle, partial) → void
        tft.setPowerControl(35, 0);                                                                         // GVDD and step-up, (vrh 3..63, bt 0..3) → void
        tft.setVcom(62, 40);                                                                                // VCOM levels, (vmh 0..127, vml 0..100) → void
        tft.setVcomOffset(-58);                                                                             // VCOM offset, (offset -63..63) → void
        byte[] positive = {0x0F, 0x31, 0x2B, 0x0C, 0x0E, 0x08, 0x4E, (byte) 0xF1, 0x37, 0x07, 0x10, 0x03, 0x0E, 0x09, 0x00};
        byte[] negative = {0x00, 0x0E, 0x14, 0x03, 0x11, 0x07, 0x31, (byte) 0xC1, 0x48, 0x08, 0x0F, 0x0C, 0x31, 0x36, 0x0F};
        tft.setGammaTable(positive, negative);                                                              // gamma tables, (positive 15 B, negative 15 B) → void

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
