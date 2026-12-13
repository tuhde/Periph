///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.DisplayConnection;
import it.uhde.periph.connection.SysfsOutputPin;
import it.uhde.periph.connection.WireMode;
import it.uhde.periph.chips.display.St7789Full;

// ST7789 complete example: every Full method on a 240 x 320 IPS TFT module.
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RES=GPIO17, BL=GPIO24.

public class Complete {
    public static void main(String[] args) throws Exception {
        var connection = DisplayConnection.hardware(0, 0, 32_000_000, new SysfsOutputPin(25), new SysfsOutputPin(17), null, WireMode.SIMPLEX) // open display connection, (bus, device, speedHz, dc, res, busy=null, wireMode)
                .withBacklight(new SysfsOutputPin(24));                                                     // attach backlight, (pin) → DisplayConnection
        var tft = new St7789Full(connection, 240, 320);                                                     // construct driver, (connection, width, height) → St7789Full
        System.out.println(tft.width() + " x " + tft.height());                                             // logical size, () → int
        tft.fill(St7789Full.BLACK);                                                                         // fill screen, (color) → void
        tft.fillRect(10, 10, 60, 40, St7789Full.RED);                                                       // fill rectangle, (x, y, w, h, color) → void
                                                                                                            // clipped to the screen; fully off screen sends nothing
        tft.drawPixel(5, 5, St7789Full.WHITE);                                                              // set one pixel, (x, y, color) → void
        tft.drawHLine(0, 60, 240, St7789Full.YELLOW);                                                       // horizontal line, (x, y, length, color) → void
        tft.drawVLine(120, 0, 320, St7789Full.CYAN);                                                        // vertical line, (x, y, length, color) → void
        tft.drawLine(0, 0, 239, 319, St7789Full.GREEN);                                                     // line, (x0, y0, x1, y1, color) → void
                                                                                                            // Bresenham, straight runs are sent as one window
        tft.drawRect(80, 80, 80, 60, St7789Full.MAGENTA, false);                                            // rectangle, (x, y, w, h, color, fill) → void
        tft.drawRect(90, 90, 60, 40, St7789Full.color565(255, 128, 0), true);                               // filled rectangle, (x, y, w, h, color, fill) → void
                                                                                                            // color565 packs (r, g, b) → RGB565
        var sprite = new short[256];
        for (int i = 0; i < 256; i++) sprite[i] = (short) (((i / 16 + i % 16) & 1) != 0 ? St7789Full.WHITE : St7789Full.BLUE);
        tft.blit(20, 200, 16, 16, sprite);                                                                  // copy bitmap, (x, y, w, h, pixels) → void
                                                                                                            // also takes big-endian bytes
        var row = new short[120];
        for (int x = 0; x < 120; x++) row[x] = (short) St7789Full.color565(x * 2, x * 2, x * 2);
        tft.beginPixels(60, 240, 120, 16);                                                                  // open memory write, (x, y, w, h) → void
                                                                                                            // window must lie inside the screen
        for (int i = 0; i < 15; i++) tft.writePixels(row);                                                     // append pixels, (pixels) → void
        tft.writePixels(new byte[240]);                                                                     // append pixels, (data) → void
        tft.endPixels();                                                                                    // close memory write, () → void
        Thread.sleep(2000);

        tft.setRotation(1);                                                                                 // orientation, (rotation 0..3) → void
                                                                                                            // MADCTL; the screen is not redrawn
        tft.fillRect(0, 0, 40, 20, St7789Full.RED);                                                         // fill rectangle, (x, y, w, h, color) → void
        tft.setRotation(0);                                                                                 // orientation, (rotation 0..3) → void
        tft.setColorOrder(true);                                                                            // colour order, (bgr) → void
        Thread.sleep(1000);
        tft.setColorOrder(false);                                                                           // colour order, (bgr) → void
        tft.setInversion(false);                                                                            // inversion, (on) → void
        Thread.sleep(1000);
        tft.setInversion(true);                                                                             // inversion, (on) → void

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
        tft.setContentAdaptive(1, 1);                                                                       // adaptive brightness, (mode 0..3, enhancement -1|0|1|3) → void
        tft.setFrameRate(15, false);                                                                        // frame rate, (rtn 0..31, columnInversion) → void
                                                                                                            // 15 = 60 Hz at the default porches
        tft.setPorch(12, 12);                                                                               // porches, (back 1..127, front 1..127) → void
        tft.setGateVoltage(3, 5);                                                                           // gate voltages, (vgh 0..7, vgl 0..7) → void
        tft.setVcom(32);                                                                                    // VCOM, (code 0..63) → void
        tft.setVrh(11);                                                                                     // VRH, (code 0..39) → void
        tft.setVdv(32);                                                                                     // VDV, (code 0..63) → void
        tft.setPowerControl(2, 2, 1);                                                                       // analog supply, (avdd 0..2, avcl 0..2, vds 0..3) → void
        byte[] positive = {(byte) 0xD0, 0x04, 0x0D, 0x11, 0x13, 0x2B, 0x3F, 0x54, 0x4C, 0x18, 0x0D, 0x0B, 0x1F, 0x23};
        byte[] negative = {(byte) 0xD0, 0x04, 0x0C, 0x11, 0x13, 0x2C, 0x3F, 0x44, 0x51, 0x2F, 0x1F, 0x1F, 0x20, 0x23};
        tft.setGammaTable(positive, negative);                                                              // gamma tables, (positive 14 B, negative 14 B) → void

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
