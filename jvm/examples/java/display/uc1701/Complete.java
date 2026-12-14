///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-java:${periph.version:RELEASE}

import it.uhde.periph.connection.DisplayConnection;
import it.uhde.periph.connection.SysfsOutputPin;
import it.uhde.periph.connection.WireMode;
import it.uhde.periph.chips.display.UC1701Full;

// UC1701 complete example: 102 x 64 monochrome LCD (EA DOGS102) on a Raspberry Pi.
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCK=GPIO11, CS0=GPIO8 (CE0), CD=GPIO25, RST=GPIO17.
// Complete: every Full method (the NT7534 classes swap setTempCompensation for setNLine).

public class Complete {
    public static void main(String[] args) throws Exception {
        var connection = DisplayConnection.hardware(0, 0, 4_000_000, new SysfsOutputPin(25), new SysfsOutputPin(17), null, WireMode.SIMPLEX); // open display connection, (bus, device, speedHz, dc, res, busy=null, wireMode)
        var lcd = new UC1701Full(connection); // construct driver, (connection) → UC1701Full
                                              // width 102, height 64, column offset 30, bias 9, ratio 7, contrast 16

        lcd.clear(); // clear framebuffer, () → void
                     // the panel is unchanged until show()
        lcd.fill(true); // fill framebuffer, (on) → void
        lcd.fill(false); // fill framebuffer, (on) → void
        lcd.drawRect(0, 0, 102, 64, true, false); // draw rectangle, (x, y, w, h, on, fill) → void
        lcd.drawLine(0, 0, 101, 63, true); // draw line, (x0, y0, x1, y1, on) → void
        lcd.drawRect(10, 10, 30, 20, true, true); // draw rectangle, (x, y, w, h, on, fill) → void
        lcd.setPixel(51, 32, true); // set pixel, (x, y, on) → void
        var lit = lcd.getPixel(51, 32); // read framebuffer pixel, (x, y) → boolean
                                        // reads the framebuffer, not the panel
        lcd.blit(80, 16, new byte[] {0x3C, 0x42, (byte) 0x81, (byte) 0xA5, (byte) 0x81, (byte) 0xA5, (byte) 0x99, 0x42}, 1); // copy bitmap, (x, y multiple of 8, columns, heightPages) → void
        lcd.show(); // send framebuffer to the display, () → void
        Thread.sleep(2000);
        lcd.showPage(2); // send one framebuffer page, (page 0..7) → void
        lcd.writeIcons(new byte[102]); // write the icon line, (width bytes, bit 0 used) → void

        // Contrast: the ratio is the coarse control, the electronic volume the fine one.
        lcd.setContrast(24); // set electronic volume, (value 0..63) → void
                             // at ratios 5..7 limited to 62, 48 and 37 (VLCD below 11.5 V)
        lcd.setResistorRatio(6); // set regulator resistor ratio, (ratio code 0..7) → void
        lcd.setBias(7); // set LCD bias, (7 or 9) → void
        Thread.sleep(1000);
        lcd.setBias(9); // set LCD bias, (7 or 9) → void
        lcd.setResistorRatio(7); // set regulator resistor ratio, (ratio code 0..7) → void
        lcd.setContrast(16); // set electronic volume, (value 0..63) → void
        lcd.setTempCompensation(-0.05); // set temperature compensation, (-0.05 or -0.11 %/°C) → void
                                         // UC1701 only
        lcd.setTempCompensation(-0.11); // set temperature compensation, (-0.05 or -0.11 %/°C) → void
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
                     // display off, all pixels on
        Thread.sleep(1000);
        lcd.wake(); // leave power save, () → void
        lcd.refresh(); // refresh the controller, () → void
                       // software reset, every cached setting again, then the picture
        lcd.sendCommand(0xE3); // send raw command stream, (bytes...) → void
                               // NOP
        // lcd.setNLine(13);       // N-line inversion, (lines 0..32) → void — NT7534Full only, in place of setTempCompensation
        // lcd.sendCommand(0xE2);  // before cutting power: discharges the LCD capacitors
        System.out.println("pixel read back: " + lit);
        connection.close(); // close the connection, () → void
    }
}
