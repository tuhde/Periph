///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-java:${periph.version:RELEASE}

import it.uhde.periph.connection.DisplayConnection;
import it.uhde.periph.connection.SysfsOutputPin;
import it.uhde.periph.connection.WireMode;
import it.uhde.periph.chips.display.PCD8544Full;

// PCD8544 complete example: 84 x 48 Nokia 5110 LCD module on a Raspberry Pi.
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CE=GPIO8 (CE0), DC=GPIO25, RST=GPIO17.
// Complete: every Full method - drawing, contrast, modes, power-down.

public class Complete {
    public static void main(String[] args) throws Exception {
        var connection = DisplayConnection.hardware(0, 0, 4_000_000, new SysfsOutputPin(25), new SysfsOutputPin(17), null, WireMode.SIMPLEX); // open display connection, (bus, device, speedHz, dc, res, busy=null, wireMode)
        var lcd = new PCD8544Full(connection); // construct driver, (connection, contrast=60 0..90, bias=3 0..7, tempCoefficient=0 0..3) → PCD8544Full

        // Contrast troubleshooting: blank screen → VOP too low, solid black → too high; adjust
        // contrast first, then bias (many Nokia modules use bias 4).

        // Framebuffer drawing: everything is composed in RAM and sent with show().
        lcd.clear(); // clear framebuffer, () → void
        // the panel is unchanged until show()
        lcd.fill(true); // fill framebuffer, (on) → void
        lcd.fill(false); // fill framebuffer, (on) → void
        lcd.drawRect(0, 0, 84, 48, true, false); // draw rectangle, (x, y, w, h, on, fill) → void
        lcd.drawLine(0, 0, 83, 47, true); // draw line, (x0, y0, x1, y1, on) → void
        lcd.drawRect(6, 6, 20, 14, true, true); // draw rectangle, (x, y, w, h, on, fill) → void
        lcd.setPixel(42, 24, true); // set pixel, (x, y, on) → void
        boolean lit = lcd.getPixel(42, 24); // read framebuffer pixel, (x, y) → boolean
        // reads the framebuffer, not the panel
        byte[] icon = {0x3C, 0x42, (byte) 0x81, (byte) 0xA5, (byte) 0x81, (byte) 0xA5, (byte) 0x99, 0x42};
        lcd.blit(60, 16, icon, 1); // copy bitmap, (x, y multiple of 8, columns, heightPages) → void
        lcd.show(); // send framebuffer to the display, () → void
        Thread.sleep(2000);
        lcd.showPage(2); // send one framebuffer bank, (page 0..5) → void
        // cheaper partial update of 8 rows

        // LCD drive: contrast (VOP) first, bias second.
        lcd.setContrast(70); // set LCD voltage VOP, (value 0..90) → void
        // VLCD = 3.06 V + VOP * 0.06 V; 0 switches the generator off
        Thread.sleep(1000);
        lcd.setContrast(60); // set LCD voltage VOP, (value 0..90) → void
        lcd.setBias(4); // set bias system, (bias 0..7) → void
        // 1/(11 - bias)
        Thread.sleep(1000);
        lcd.setBias(3); // set bias system, (bias 0..7) → void
        lcd.setTempCoefficient(2); // set VLCD temperature coefficient, (tc 0..3) → void
        // about 1, 9, 17, 24 mV/K
        lcd.setTempCoefficient(0); // set VLCD temperature coefficient, (tc 0..3) → void

        // Display modes.
        lcd.setInvert(true); // invert display, (on) → void
        // RAM is unchanged
        Thread.sleep(1000);
        lcd.setInvert(false); // invert display, (on) → void
        lcd.setAllOn(true); // force all segments on, (on) → void
        // RAM is kept
        Thread.sleep(1000);
        lcd.setAllOn(false); // force all segments on, (on) → void
        lcd.setDisplay(false); // display on/off, (on) → void
        // off blanks the panel; RAM and settings are kept
        Thread.sleep(1000);
        lcd.setDisplay(true); // display on/off, (on) → void

        // Power, maintenance and raw commands.
        lcd.sleep(); // enter power-down, () → void
        // blanks and zeroes the display RAM, keeps the framebuffer
        Thread.sleep(1000);
        lcd.wake(); // leave power-down, () → void
        // rewrites the RAM from the framebuffer
        lcd.refresh(); // reset and restore the controller, () → void
        // hardware reset, every cached setting, the picture
        lcd.sendCommand(0x00); // send raw command bytes, (bytes...) → void
        // NOP; leave the basic instruction set selected
        System.out.println("pixel read back: " + lit);
        connection.close(); // close the connection, () → void
    }
}
