///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0
// SSD1327 complete example: 1.5" 128 x 128 16-gray OLED module (SSD1327) over I2C on a Raspberry Pi (JVM).
// Wiring: SDA=GPIO2, SCL=GPIO3 (/dev/i2c-1), VCC = 3V3, panel supply VCC (8-18 V) on the module; address 0x3C (SA0 = VSS) or 0x3D (SA0 = VCI). For 4-wire SPI use SSD1327SpiFull with a display connection (no BUSY). Complete use: drawing, bitmaps, partial update, contrast, modes, flip, scroll and sleep.

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.display.SSD1327Full;

public class Complete {
    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.decode(System.getenv().getOrDefault("I2C_ADDR", "0x3C"));
        try (var conn = new I2CConnection(bus, addr)) {                   // open I2C connection, (bus, address=0x3C) → I2CConnection
            var lcd = new SSD1327Full(conn);                                      // construct driver, (connection, width=128, height=128, remap=0x00) → SSD1327Full

            lcd.clear(0);                                                     // clear framebuffer, (gray 0..15) → void
            lcd.fill(3);                                                      // fill framebuffer, (gray 0..15) → void
            lcd.setPixel(64, 64, 15);                                         // set pixel, (x, y, gray 0..15) → void
            System.out.println(lcd.getPixel(64, 64));                         // read framebuffer pixel, (x, y) → gray 0..15
            lcd.drawLine(0, 0, 127, 127, 15);                                 // draw line, (x0, y0, x1, y1, gray) → void
            lcd.drawRect(10, 10, 50, 30, 12, false);                          // draw rectangle outline, (x, y, w, h, gray, fill) → void
            lcd.drawRect(70, 10, 50, 30, 8, true);                            // draw filled rectangle, (x, y, w, h, gray, fill) → void
            lcd.blit(10, 60, new byte[] {0x3C, 0x42, (byte) 0x81, (byte) 0x81, (byte) 0x81, (byte) 0x81, 0x42, 0x3C}, 8, 8, 15);// copy 1-bpp bitmap, (x, y, data, w, h, gray) → void
            lcd.blitGray(30, 60, new byte[] {0x10, 0x32, 0x54, 0x76}, 8, 1);  // copy 4-bpp bitmap, (x, y, data, w, h) → void
            lcd.show();                                                       // send framebuffer to the display, () → void
            lcd.drawRect(100, 100, 20, 20, 15, true);
            lcd.showRegion(100, 100, 20, 20);                                 // send a window only, (x, y, w, h) → void

            lcd.setContrast(0x40);                                            // set contrast, (value 0..255) → void
            lcd.setInvert(true);                                              // invert display, (on) → void
            Thread.sleep(500);
            lcd.setInvert(false);
            lcd.setAllOn(1);                                                  // test modes, (mode 0 normal, 1 all GS15, 2 all GS0) → void
            Thread.sleep(500);
            lcd.setAllOn(0);
            lcd.setFlip(true, false);                                         // mirror the picture, (horizontal, vertical) → void
            Thread.sleep(500);
            lcd.setFlip(false, false);
            lcd.setRemap(0x00);                                               // raw re-map byte, (value) → void
            lcd.setStartLine(0);                                              // display start line, (line 0..127) → void
            lcd.setDisplayOffset(0);                                          // display offset, (offset 0..127) → void
            lcd.setMultiplex(128);                                            // multiplex ratio, (ratio 16..128) → void
            lcd.setClock(1, 0);                                               // clock, (divide 1..16, osc 0..15) → void
            lcd.setPhaseLength(4, 7);                                         // phase length, (phase1 1..15, phase2 1..15) → void
            lcd.setSecondPrecharge(false, 4);                                 // second pre-charge, (enable, period 1..15) → void
            lcd.setPrechargeVoltage(5);                                       // pre-charge voltage, (value 0..8) → void
            lcd.setVcomh(5);                                                  // VCOMH level, (value 0..7) → void
            lcd.setGrayTable(new int[] {1, 2, 3, 4, 6, 8, 10, 12, 14, 16, 18, 20, 22, 24, 28});// gray table, (15 strictly increasing widths 1..63, or null) → void
            lcd.setGrayTable(null);                                           // linear gray table
            lcd.setVddRegulator(true);                                        // VDD regulator, (internal) → void
            lcd.setExternalVsl(false);                                        // external VSL, (external) → void
            lcd.setGpio(2);                                                   // GPIO pins, (mode 0..3) → void
            lcd.setCommandLock(false);                                        // command lock, (lock) → void
            lcd.sendCommand(0x84);                                            // raw command bytes, (values...) → void
            lcd.setDisplay(true);                                             // display on/off, (on) → void

            lcd.setScrollHorizontal(true, 0, 127, 0, 0, 63);                  // scroll setup, (right, startRow, endRow, interval 0..7, startCol, endCol) → void
            lcd.scrollStart();                                                // start scrolling, () → void
            Thread.sleep(3000);
            lcd.scrollStop();                                                 // stop scrolling and rewrite the RAM, () → void
            lcd.sleep(true);                                                  // enter sleep, (deep) → void
            Thread.sleep(1000);
            lcd.wake();                                                       // leave sleep, () → void
        }
    }
}
