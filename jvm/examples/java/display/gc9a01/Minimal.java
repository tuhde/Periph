///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-java:${periph.version:RELEASE}

import it.uhde.periph.connection.DisplayConnection;
import it.uhde.periph.connection.SysfsOutputPin;
import it.uhde.periph.connection.WireMode;
import it.uhde.periph.chips.display.Gc9a01Minimal;

// GC9A01 minimal example: round 240 x 240 TFT module on a Raspberry Pi.
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RES=GPIO17, BL=GPIO24.
// Minimal use: fills, a rectangle, a pixel and a colour sweep.

public class Minimal {
    public static void main(String[] args) throws Exception {
        var connection = DisplayConnection.hardware(0, 0, 10_000_000, new SysfsOutputPin(25), new SysfsOutputPin(17), null, WireMode.SIMPLEX) // open display connection, (bus, device, speedHz, dc, res, busy=null, wireMode)
                .withBacklight(new SysfsOutputPin(24));                                                     // attach backlight, (pin) → DisplayConnection
        var tft = new Gc9a01Minimal(connection);                                                  // construct driver, (connection, rotation=0, mirrorX=true, invert=true, bgr=true) → Gc9a01Minimal
        tft.fill(Gc9a01Minimal.BLUE);                                                                      // fill screen, (color) → void
        tft.fillRect(70, 50, 100, 60, Gc9a01Minimal.RED);                                                  // fill rectangle, (x, y, w, h, color) → void
        tft.drawPixel(120, 120, Gc9a01Minimal.WHITE);                                                      // set one pixel, (x, y, color) → void
        for (int n = 0; n < 256; n += 8) {
            int color = Gc9a01Minimal.color565(n, 255 - n, 128);                                            // pack RGB888, (r, g, b) → int RGB565
            tft.fillRect(40, 130, 160, 40, color);                                                          // fill rectangle, (x, y, w, h, color) → void
            Thread.sleep(50);
        }
        connection.close();
    }
}
