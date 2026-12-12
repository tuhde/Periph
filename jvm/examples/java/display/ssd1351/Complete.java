///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.DisplayConnection;
import it.uhde.periph.connection.SysfsOutputPin;
import it.uhde.periph.connection.WireMode;
import it.uhde.periph.chips.display.Ssd1351Minimal;
import it.uhde.periph.chips.display.Ssd1351Full;

// SSD1351 complete example: Waveshare 1.5inch RGB OLED on a Raspberry Pi.
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17 (no BUSY line).
// Complete use: every Full method.

public class Complete {
    public static void main(String[] args) throws Exception {
        var dc = new SysfsOutputPin(25);                                                                    // create D/C# pin, (gpio=25) → OutputPin
        var res = new SysfsOutputPin(17);                                                                   // create RES# pin, (gpio=17) → OutputPin
        var connection = DisplayConnection.hardware(0, 0, 8000000, dc, res, null, WireMode.SIMPLEX);        // open display connection, (bus, device, speedHz, dc, res, busy=null, wireMode)
        var oled = new Ssd1351Full(connection, 128, 128, 0x44);                                             // construct driver, (connection, width, height, remap) → Ssd1351Full
        oled.clear(Ssd1351Minimal.BLACK);                                                                   // fill framebuffer, (color)
        oled.fill(Ssd1351Minimal.BLUE);                                                                     // fill framebuffer, (color)
        oled.drawRect(0, 0, 128, 128, Ssd1351Minimal.WHITE, false);                                         // draw rectangle, (x, y, w, h, color, fill)
        oled.drawRect(8, 8, 40, 30, Ssd1351Minimal.RED, true);                                              // draw rectangle, (x, y, w, h, color, fill)
        oled.drawLine(0, 0, 127, 127, Ssd1351Minimal.GREEN);                                                // software line, (x0, y0, x1, y1, color)
        oled.drawLine(0, 127, 127, 0, Ssd1351Minimal.CYAN);                                                 // software line, (x0, y0, x1, y1, color)
        var sprite = new byte[128];
        for (int i = 0; i < 64; i++) {
            int c = (((i / 8) + (i % 8)) & 1) == 1 ? Ssd1351Minimal.YELLOW : Ssd1351Minimal.MAGENTA;
            sprite[2 * i] = (byte) (c >> 8);
            sprite[2 * i + 1] = (byte) c;
        }
        oled.blit(90, 10, sprite, 8, 8);                                                                    // copy RGB565 bitmap, (x, y, data, w, h)
        oled.setPixel(64, 64, Ssd1351Minimal.WHITE);                                                        // set one pixel, (x, y, color)
        System.out.println(Integer.toHexString(oled.getPixel(64, 64)));                                     // read framebuffer pixel, (x, y) → int RGB565
        oled.show();                                                                                        // send framebuffer, () → void
        Thread.sleep(2000);
        oled.fill(Ssd1351Minimal.BLACK);                                                                    // fill framebuffer, (color)
        oled.drawRect(40, 40, 48, 48, Ssd1351Minimal.WHITE, true);                                          // draw rectangle, (x, y, w, h, color, fill)
        oled.showRegion(32, 32, 64, 64);                                                                    // send region, (x, y, w, h)
        Thread.sleep(2000);
        oled.setDisplayMode(Ssd1351Full.MODE_INVERSE);                                                      // display mode, (mode)
        Thread.sleep(1500);
        oled.setDisplayMode(Ssd1351Full.MODE_ON);                                                           // display mode, (mode)
        Thread.sleep(1000);
        oled.setDisplayMode(Ssd1351Full.MODE_OFF);                                                          // display mode, (mode)
        Thread.sleep(1000);
        oled.setDisplayMode(Ssd1351Full.MODE_NORMAL);                                                       // display mode, (mode)
        oled.setContrast(0x30, 0x30, 0x30);                                                                 // channel contrast, (a, b, c) 0..255
        Thread.sleep(1000);
        oled.setContrast(0x8A, 0x51, 0x8A);                                                                 // channel contrast, (a, b, c) 0..255
        oled.setMasterContrast(4);                                                                          // master contrast, (n 1..16) n/16
        Thread.sleep(1000);
        oled.setMasterContrast(16);                                                                         // master contrast, (n 1..16) n/16
        oled.setFlip(true, false);                                                                          // mirror, (horizontal, vertical)
        oled.show();                                                                                        // send framebuffer, () → void
        Thread.sleep(1500);
        oled.setFlip(false, false);                                                                         // mirror, (horizontal, vertical)
        oled.setColorOrder(false);                                                                          // colour sequence, (bgr)
        oled.show();                                                                                        // send framebuffer, () → void
        Thread.sleep(1500);
        oled.setColorOrder(true);                                                                           // colour sequence, (bgr)
        oled.setStartLine(32);                                                                              // RAM row shown at COM0, (line 0..127)
        Thread.sleep(1000);
        oled.setStartLine(0);                                                                               // RAM row shown at COM0, (line 0..127)
        oled.setDisplayOffset(0);                                                                           // vertical COM shift, (offset 0..127)
        oled.setMultiplex(128);                                                                             // multiplex ratio, (ratio 16..128)
        oled.setClock(0, 15);                                                                               // clock, (divideCode 0..10, osc 0..15)
        oled.setPhaseLength(2, 8);                                                                          // phase lengths, (phase1, phase2)
        oled.setSecondPrecharge(8);                                                                         // second pre-charge, (period 1..15)
        oled.setPrechargeVoltage(0x17);                                                                     // pre-charge voltage, (value 0..31)
        oled.setVcomh(5);                                                                                   // VCOMH, (value 0..7)
        oled.setGrayTable(null);                                                                            // linear gray table, (settings=null)
        oled.setVsl(false);                                                                                 // VSL source, (internal)
        oled.setVddRegulator(true);                                                                         // VDD regulator, (internal)
        oled.setGpio(0, 0);                                                                                 // GPIO modes, (gpio0, gpio1)
        oled.setCommandLock(false);                                                                         // command lock, (lock)
        oled.scrollHorizontal(true, 1, 0, 128, 1);                                                          // scroll setup, (right, columns, startRow, rows, interval 1..3)
        oled.scrollStart();                                                                                 // start scrolling, ()
        Thread.sleep(4000);
        oled.scrollStop();                                                                                  // stop scrolling and redraw RAM, ()
        oled.sleep(false);                                                                                  // sleep, (deep)
        Thread.sleep(1000);
        oled.wake();                                                                                        // wake, ()
        oled.sendCommand(0xA6);                                                                             // raw command, (command, params...)
        oled.displayOff();                                                                                  // display off, ()
        connection.close();
    }
}
