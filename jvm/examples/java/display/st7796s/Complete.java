///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-java:${periph.version:RELEASE}

import it.uhde.periph.connection.DisplayConnection;
import it.uhde.periph.connection.SysfsOutputPin;
import it.uhde.periph.connection.WireMode;
import it.uhde.periph.chips.display.St7796sFull;

// ST7796S complete example: every Full method on a 320 x 480 TFT module.
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RES=GPIO17, BL=GPIO24.

public class Complete {
    public static void main(String[] args) throws Exception {
        var connection = DisplayConnection.hardware(0, 0, 15_000_000, new SysfsOutputPin(25), new SysfsOutputPin(17), null, WireMode.SIMPLEX) // open display connection, (bus, device, speedHz, dc, res, busy=null, wireMode)
                .withBacklight(new SysfsOutputPin(24));                                                     // attach backlight, (pin) → DisplayConnection
        var tft = new St7796sFull(connection);                                                     // construct driver, (connection, rotation=0, mirrorX=true, invert=false, bgr=true) → St7796sFull
        System.out.println(tft.width() + " x " + tft.height());                                             // logical size, () → int
        tft.fill(St7796sFull.BLACK);                                                                         // fill screen, (color) → void
        tft.fillRect(10, 10, 60, 40, St7796sFull.RED);                                                       // fill rectangle, (x, y, w, h, color) → void
                                                                                                            // clipped to the screen; fully off screen sends nothing
        tft.drawPixel(5, 5, St7796sFull.WHITE);                                                              // set one pixel, (x, y, color) → void
        tft.drawHLine(0, 60, 320, St7796sFull.YELLOW);                                                       // horizontal line, (x, y, length, color) → void
        tft.drawVLine(160, 0, 480, St7796sFull.CYAN);                                                        // vertical line, (x, y, length, color) → void
        tft.drawLine(0, 0, 319, 479, St7796sFull.GREEN);                                                     // line, (x0, y0, x1, y1, color) → void
                                                                                                            // Bresenham, straight runs are sent as one window
        tft.drawRect(80, 80, 80, 60, St7796sFull.MAGENTA, false);                                            // rectangle, (x, y, w, h, color, fill) → void
        tft.drawRect(90, 90, 60, 40, St7796sFull.color565(255, 128, 0), true);                               // filled rectangle, (x, y, w, h, color, fill) → void
                                                                                                            // color565 packs (r, g, b) → RGB565
        var sprite = new short[256];
        for (int i = 0; i < 256; i++) sprite[i] = (short) (((i / 16 + i % 16) & 1) != 0 ? St7796sFull.WHITE : St7796sFull.BLUE);
        tft.blit(20, 200, 16, 16, sprite);                                                                  // copy bitmap, (x, y, w, h, pixels) → void
                                                                                                            // also takes big-endian bytes
        var row = new short[120];
        for (int x = 0; x < 120; x++) row[x] = (short) St7796sFull.color565(x * 2, x * 2, x * 2);
        tft.beginPixels(60, 240, 120, 16);                                                                  // open memory write, (x, y, w, h) → void
                                                                                                            // window must lie inside the screen
        for (int i = 0; i < 15; i++) tft.writePixels(row);                                                     // append pixels, (pixels) → void
        tft.writePixels(new byte[240]);                                                                     // append pixels, (data) → void
        tft.endPixels();                                                                                    // close memory write, () → void
        Thread.sleep(2000);

        tft.setRotation(1);                                                                                 // orientation, (rotation 0..3) → void
                                                                                                            // MADCTL; the screen is not redrawn
        tft.fillRect(0, 0, 40, 20, St7796sFull.RED);                                                         // fill rectangle, (x, y, w, h, color) → void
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
        } catch (IllegalArgumentException e) { // not supported: the ST7796S has no gamma curves
            System.out.println(e.getMessage());
        }
        tft.setBrightness(128);                                                                     // display brightness, (value 0..255) → void
        tft.setContentAdaptive(1);                                                                  // adaptive brightness, (mode 0..3) → void
        tft.setFrameRate(10, 16, 0);                                                                // frame rate 60 Hz, (frs=10, rtna=16, diva=0) → void
        tft.setDotInversion(1);                                                                     // drive inversion, (dots 0, 1, 2) → void
        tft.setPowerControl(6);                                                                     // grayscale voltage, (vrh 0..39) → void
        tft.setGateVoltages(2, 5);                                                                  // gate voltages, (vghs 0..7, vgls 0..7) → void
        tft.setVcom(24);                                                                            // VCOM level, (vcmp 0..63) → void
        tft.setVcomOffset(0);                                                                       // VCOM offset, (offset -32..31) → void
        var positive = new byte[] {(byte) 0xF0, 0x09, 0x0B, 0x06, 0x04, 0x15, 0x2F, 0x54, 0x42, 0x3C, 0x17, 0x14, 0x18, 0x1B};
        var negative = new byte[] {(byte) 0xE0, 0x09, 0x0B, 0x06, 0x04, 0x03, 0x2B, 0x43, 0x42, 0x3B, 0x16, 0x14, 0x17, 0x1B};
        tft.setGammaTable(positive, negative);                                                      // gamma tables, (positive 14 B, negative 14 B) → void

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
