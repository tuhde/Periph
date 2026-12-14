///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-java:${periph.version:RELEASE}

import it.uhde.periph.connection.DisplayConnection;
import it.uhde.periph.connection.SysfsOutputPin;
import it.uhde.periph.connection.WireMode;
import it.uhde.periph.chips.display.ST7565Full;

// ST7565 complete example: 128 x 64 monochrome LCD (EA DOGM128 or similar) on a Raspberry Pi.
// Wiring: SI=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS1B=GPIO8 (CE0), A0=GPIO25, RSTB=GPIO17.
// Complete: every Full method (setNLine / setHighPower exist only on the ST7567 classes).

public class Complete {
    public static void main(String[] args) throws Exception {
        var connection = DisplayConnection.hardware(0, 0, 4_000_000, new SysfsOutputPin(25), new SysfsOutputPin(17), null, WireMode.SIMPLEX); // open display connection, (bus, device, speedHz, dc, res, busy=null, wireMode)
        var lcd = new ST7565Full(connection); // construct driver, (connection) → ST7565Full
                                              // width 128, height 64, column offset 4, bias 9, ratio 6.5, contrast 22

        lcd.clear(); // clear framebuffer, () → void
                     // the panel is unchanged until show()
        lcd.fill(true); // fill framebuffer, (on) → void
        lcd.fill(false); // fill framebuffer, (on) → void
        lcd.drawRect(0, 0, 128, 64, true, false); // draw rectangle, (x, y, w, h, on, fill) → void
        lcd.drawLine(0, 0, 127, 63, true); // draw line, (x0, y0, x1, y1, on) → void
        lcd.drawRect(10, 10, 30, 20, true, true); // draw rectangle, (x, y, w, h, on, fill) → void
        lcd.setPixel(64, 32, true); // set pixel, (x, y, on) → void
        var lit = lcd.getPixel(64, 32); // read framebuffer pixel, (x, y) → boolean
                                        // reads the framebuffer, not the panel
        lcd.blit(100, 16, new byte[] {0x3C, 0x42, (byte) 0x81, (byte) 0xA5, (byte) 0x81, (byte) 0xA5, (byte) 0x99, 0x42}, 1); // copy bitmap, (x, y multiple of 8, columns, heightPages) → void
        lcd.show(); // send framebuffer to the display, () → void
        Thread.sleep(2000);
        lcd.showPage(2); // send one framebuffer page, (page 0..7) → void
        lcd.writeIcons(new byte[128]); // write the icon line, (width bytes, bit 0 used) → void

        // Contrast: the ratio is the coarse control, the electronic volume the fine one.
        lcd.setContrast(30); // set electronic volume, (value 0..63) → void
        lcd.setRegulationRatio(6.0); // set regulator resistor ratio, (ratio 3.0..6.5 step 0.5) → void
        lcd.setBias(7); // set LCD bias, (7 or 9) → void
        Thread.sleep(1000);
        lcd.setBias(9); // set LCD bias, (7 or 9) → void
        lcd.setRegulationRatio(6.5); // set regulator resistor ratio, (ratio 3.0..6.5 step 0.5) → void
        lcd.setContrast(22); // set electronic volume, (value 0..63) → void
        lcd.setBooster(4); // set booster level, (4, 5 or 6) → void
                           // on the ST7565R it must match the capacitor wiring
        lcd.setPower(true, true, true); // power control, (booster, regulator, follower) → void

        // Display modes and orientation.
        lcd.setInvert(true); // invert display, (on) → void
        Thread.sleep(1000);
        lcd.setInvert(false); // invert display, (on) → void
        lcd.setAllOn(true); // force all pixels on, (on) → void
        Thread.sleep(1000);
        lcd.setAllOn(false); // force all pixels on, (on) → void
        lcd.setFlip(true, true); // mirror display, (horizontal, vertical) → void
                                 // relative to the configured orientation
        Thread.sleep(1500);
        lcd.setFlip(false, false); // mirror display, (horizontal, vertical) → void
        for (int line = 0; line < 64; line += 2) {
            lcd.setStartLine(line); // scroll the image up, (line 0..63) → void
            Thread.sleep(50);
        }
        lcd.setStartLine(0); // scroll the image up, (line 0..63) → void

        // Power, maintenance and raw commands.
        lcd.setDisplay(false); // display on/off, (on) → void
        Thread.sleep(1000);
        lcd.setDisplay(true); // display on/off, (on) → void
        lcd.sleep(); // enter power save, () → void
                     // allow 250 ms before removing power
        Thread.sleep(1000);
        lcd.wake(); // leave power save, () → void
        lcd.refresh(); // refresh the controller, () → void
                       // software reset, every cached setting again, then the picture
        lcd.sendCommand(0xE3); // send raw command stream, (bytes...) → void
                               // NOP
        // lcd.setNLine(13);       // N-line inversion, (lines 0..32) → void — ST7567A classes only
        // lcd.setHighPower(true); // high-power mode, (on) → void — ST7567A classes only
        System.out.println("pixel read back: " + lit);
        connection.close(); // close the connection, () → void
    }
}
