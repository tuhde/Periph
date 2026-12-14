///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-java:${periph.version:RELEASE}

import it.uhde.periph.connection.DisplayConnection;
import it.uhde.periph.connection.SysfsOutputPin;
import it.uhde.periph.connection.WireMode;
import it.uhde.periph.chips.display.Ili9488Minimal;

// ILI9488 minimal example: 320 x 480 TFT module on a Raspberry Pi.
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RES=GPIO17, BL=GPIO24.
// Minimal use: fills, a rectangle, a pixel and a colour sweep.

public class Minimal {
    public static void main(String[] args) throws Exception {
        var connection = DisplayConnection.hardware(0, 0, 20_000_000, new SysfsOutputPin(25), new SysfsOutputPin(17), null, WireMode.SIMPLEX) // open display connection, (bus, device, speedHz, dc, res, busy=null, wireMode)
                .withBacklight(new SysfsOutputPin(24));                                                     // attach backlight, (pin) → DisplayConnection
        var tft = new Ili9488Minimal(connection);                                                  // construct driver, (connection, rotation=0, mirrorX=true, invert=false, bgr=true) → Ili9488Minimal
        tft.fill(Ili9488Minimal.BLUE);                                                                      // fill screen, (color) → void
        tft.fillRect(40, 40, 160, 100, Ili9488Minimal.RED);                                                  // fill rectangle, (x, y, w, h, color) → void
        tft.drawPixel(160, 240, Ili9488Minimal.WHITE);                                                      // set one pixel, (x, y, color) → void
        for (int n = 0; n < 256; n += 8) {
            int color = Ili9488Minimal.color565(n, 255 - n, 128);                                            // pack RGB888, (r, g, b) → int RGB565
            tft.fillRect(40, 180, 240, 60, color);                                                          // fill rectangle, (x, y, w, h, color) → void
            Thread.sleep(50);
        }
        connection.close();
    }
}
