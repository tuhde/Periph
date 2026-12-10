///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.DisplayConnection;
import it.uhde.periph.connection.SysfsOutputPin;
import it.uhde.periph.connection.WireMode;
import it.uhde.periph.chips.display.Ssd1351Minimal;

// SSD1351 minimal example: Waveshare 1.5inch RGB OLED on a Raspberry Pi.
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17 (no BUSY line).
// Minimal use: eight colour bars and a white frame, sent once.

public class Minimal {
    public static void main(String[] args) throws Exception {
        var dc = new SysfsOutputPin(25);                                                                    // create D/C# pin, (gpio=25) → OutputPin
        var res = new SysfsOutputPin(17);                                                                   // create RES# pin, (gpio=17) → OutputPin
        var connection = DisplayConnection.hardware(0, 0, 8000000, dc, res, null, WireMode.SIMPLEX);        // open display connection, (bus, device, speedHz, dc, res, busy=null, wireMode)
        var oled = new Ssd1351Minimal(connection, 128, 128, 0x44);                                          // construct driver, (connection, width, height, remap) → Ssd1351Minimal
        var bars = new int[] {Ssd1351Minimal.WHITE, Ssd1351Minimal.YELLOW, Ssd1351Minimal.CYAN, Ssd1351Minimal.GREEN, Ssd1351Minimal.MAGENTA, Ssd1351Minimal.RED, Ssd1351Minimal.BLUE, Ssd1351Minimal.BLACK};
        for (int y = 0; y < 128; y++) {
            for (int x = 0; x < 128; x++) {
                oled.setPixel(x, y, bars[x / 16]);                                                          // set one pixel, (x, y, color)
            }
        }
        for (int x = 0; x < 128; x++) {
            oled.setPixel(x, 0, Ssd1351Minimal.WHITE);                                                      // set one pixel, (x, y, color)
            oled.setPixel(x, 127, Ssd1351Minimal.WHITE);                                                    // set one pixel, (x, y, color)
        }
        oled.show();                                                                                        // send framebuffer, () → void
        connection.close();
    }
}
