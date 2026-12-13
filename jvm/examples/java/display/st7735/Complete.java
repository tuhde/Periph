///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.DisplayConnection;
import it.uhde.periph.connection.SysfsOutputPin;
import it.uhde.periph.connection.WireMode;
import it.uhde.periph.chips.display.St7735Full;

// ST7735 complete example: every Full method on a 1.8" 128 x 160 TFT module.
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RES=GPIO17, BL=GPIO24.

public class Complete {
    public static void main(String[] args) throws Exception {
        var connection = DisplayConnection.hardware(0, 0, 15_000_000, new SysfsOutputPin(25), new SysfsOutputPin(17), null, WireMode.SIMPLEX) // open display connection, (bus, device, speedHz, dc, res, busy=null, wireMode)
                .withBacklight(new SysfsOutputPin(24));                                                     // attach backlight, (pin) → DisplayConnection
        var tft = new St7735Full(connection);                                                               // construct driver, (connection) → St7735Full
        System.out.println(tft.width() + " x " + tft.height());                                             // logical size, () → int
        tft.fill(St7735Full.BLACK);                                                                         // fill screen, (color) → void
        tft.fillRect(10, 10, 50, 30, St7735Full.RED);                                                       // fill rectangle, (x, y, w, h, color) → void
                                                                                                            // clipped to the screen; fully off screen sends nothing
        tft.drawPixel(5, 5, St7735Full.WHITE);                                                              // set one pixel, (x, y, color) → void
        tft.drawHLine(0, 45, 128, St7735Full.YELLOW);                                                       // horizontal line, (x, y, length, color) → void
        tft.drawVLine(64, 0, 160, St7735Full.CYAN);                                                         // vertical line, (x, y, length, color) → void
        tft.drawLine(0, 0, 127, 159, St7735Full.GREEN);                                                     // line, (x0, y0, x1, y1, color) → void
                                                                                                            // Bresenham, straight runs are sent as one window
        tft.drawRect(40, 55, 48, 36, St7735Full.MAGENTA, false);                                            // rectangle, (x, y, w, h, color, fill) → void
        tft.drawRect(48, 62, 32, 22, St7735Full.color565(255, 128, 0), true);                               // filled rectangle, (x, y, w, h, color, fill) → void
                                                                                                            // color565 packs (r, g, b) → RGB565
        var sprite = new short[256];
        for (int i = 0; i < 256; i++) sprite[i] = (short) (((i / 16 + i % 16) & 1) != 0 ? St7735Full.WHITE : St7735Full.BLUE);
        tft.blit(10, 100, 16, 16, sprite);                                                                  // copy bitmap, (x, y, w, h, pixels) → void
                                                                                                            // also takes big-endian bytes
        var row = new short[100];
        for (int x = 0; x < 100; x++) row[x] = (short) St7735Full.color565(x * 2, x * 2, x * 2);
        tft.beginPixels(14, 130, 100, 16);                                                                  // open memory write, (x, y, w, h) → void
                                                                                                            // window must lie inside the screen
        for (int i = 0; i < 15; i++) tft.writePixels(row);                                                     // append pixels, (pixels) → void
        tft.writePixels(new byte[200]);                                                                     // append pixels, (data) → void
        tft.endPixels();                                                                                    // close memory write, () → void
        Thread.sleep(2000);

        tft.setRotation(1);                                                                                 // orientation, (rotation 0..3) → void
                                                                                                            // MADCTL; the screen is not redrawn
        tft.fillRect(0, 0, 40, 20, St7735Full.RED);                                                         // fill rectangle, (x, y, w, h, color) → void
        tft.setRotation(0);                                                                                 // orientation, (rotation 0..3) → void
        tft.setColorOrder(false);                                                                           // colour order, (bgr) → void
        Thread.sleep(1000);
        tft.setColorOrder(true);                                                                            // colour order, (bgr) → void
        tft.setInversion(true);                                                                             // inversion, (on) → void
        Thread.sleep(1000);
        tft.setInversion(false);                                                                            // inversion, (on) → void

        tft.setScrollArea(20, 20);                                                                          // scroll areas, (top, bottom) → void
                                                                                                            // fixed rows at top and bottom; rotation 0 only
        for (int offset = 0; offset <= 120; offset += 2) {
            tft.scroll(offset);                                                                             // scroll, (offset) → void
            Thread.sleep(10);
        }
        tft.scrollOff();                                                                                    // leave scroll mode, () → void
        tft.setPartialArea(40, 119);                                                                        // partial area, (firstRow, lastRow) → void
        Thread.sleep(1000);
        tft.partialOff();                                                                                   // normal mode, () → void
        tft.setIdle(true);                                                                                  // idle mode (8 colours), (on) → void
        Thread.sleep(1000);
        tft.setIdle(false);                                                                                 // idle mode (8 colours), (on) → void
        tft.setTearing(true, false);                                                                        // TE output, (on, hblank) → void
        tft.setTearing(false, false);                                                                       // TE output, (on, hblank) → void
        tft.setGammaCurve(2);                                                                               // gamma curve, (curve 1..4) → void
        tft.setGammaCurve(1);                                                                               // gamma curve, (curve 1..4) → void

        tft.setFrameRate(1, 44, 45);                                                                        // frame rate, (rtna 0..15, front, back) → void
                                                                                                            // 1 = about 80 Hz at 160 lines
        tft.setInversionControl(true, true, true);                                                          // inversion type, (normal, idle, partial) → void
                                                                                                            // true = column, false = dot inversion
        tft.setPowerControl(5, 2, 2);                                                                       // analog supply, (avdd 0..7, vrhp 0..31, vrhn 0..31) → void
        tft.setGateVoltage(3, 1, 1);                                                                        // gate voltages, (vgh25 0..3, vgl 0..3, vgh 0..2) → void
        tft.setVcom(14);                                                                                    // VCOM, (code 0..63) → void
        byte[] positive = {0x02, 0x1C, 0x07, 0x12, 0x37, 0x32, 0x29, 0x2D, 0x29, 0x25, 0x2B, 0x39, 0x00, 0x01, 0x03, 0x10};
        byte[] negative = {0x03, 0x1D, 0x07, 0x06, 0x2E, 0x2C, 0x29, 0x2D, 0x2E, 0x2E, 0x37, 0x3F, 0x00, 0x00, 0x02, 0x10};
        tft.setGammaTable(positive, negative);                                                              // gamma tables, (positive 16 B, negative 16 B) → void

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
