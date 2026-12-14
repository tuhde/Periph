///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-java:${periph.version:RELEASE}

import it.uhde.periph.connection.DisplayConnection;
import it.uhde.periph.connection.SysfsOutputPin;
import it.uhde.periph.connection.WireMode;
import it.uhde.periph.chips.display.ST7565Minimal;

// ST7565 minimal example: 128 x 64 monochrome LCD (EA DOGM128 or similar) on a Raspberry Pi.
// Wiring: SI=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS1B=GPIO8 (CE0), A0=GPIO25, RSTB=GPIO17.
// Minimal use: a border and a diagonal on the 128 x 64 panel.

public class Minimal {
    public static void main(String[] args) throws Exception {
        var connection = DisplayConnection.hardware(0, 0, 4_000_000, new SysfsOutputPin(25), new SysfsOutputPin(17), null, WireMode.SIMPLEX); // open display connection, (bus, device, speedHz, dc, res, busy=null, wireMode)
        var lcd = new ST7565Minimal(connection); // construct driver, (connection) → ST7565Minimal
                                                 // width 128, height 64, column offset 4, bias 9, ratio 6.5, contrast 22

        lcd.clear(); // clear framebuffer, () → void
        for (int x = 0; x < 128; x++) {
            lcd.setPixel(x, 0); // set pixel, (x 0..127, y 0..63, on=true) → void
            lcd.setPixel(x, 63); // set pixel, (x 0..127, y 0..63, on=true) → void
            lcd.setPixel(x, x / 2); // set pixel, (x 0..127, y 0..63, on=true) → void
        }
        for (int y = 0; y < 64; y++) {
            lcd.setPixel(0, y); // set pixel, (x 0..127, y 0..63, on=true) → void
            lcd.setPixel(127, y); // set pixel, (x 0..127, y 0..63, on=true) → void
        }
        lcd.show(); // send framebuffer to the display, () → void
        connection.close(); // close the connection, () → void
    }
}
