///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.DisplayConnection;
import it.uhde.periph.connection.PollingInputPin;
import it.uhde.periph.connection.SysfsOutputPin;
import it.uhde.periph.connection.WireMode;
import it.uhde.periph.chips.display.Il0376fMinimal;

// IL0376F minimal example: 200 x 300 B/W/R e-paper panel on a Raspberry Pi.
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17, BUSY=GPIO24.
// Each refresh blocks for tens of seconds.

public class Minimal {
    public static void main(String[] args) throws Exception {
        var dc = new SysfsOutputPin(25);                                                         // create D/C# pin, (gpio=25) → OutputPin
        var res = new SysfsOutputPin(17);                                                        // create RES# pin, (gpio=17) → OutputPin
        var busy = new PollingInputPin("/dev/gpiochip0", 24);                                    // create BUSY_N pin, (chip, line=24) → InputPin
        var connection = DisplayConnection.hardware(0, 0, 4000000, dc, res, busy, WireMode.SIMPLEX); // open display connection, (bus, device, speedHz, dc, res, busy, wireMode)
        // Placeholder waveform: all zero does not drive the panel. Replace it with the module vendor's
        // 120-byte LUT set (eight 15-byte tables for commands 0x20..0x27).
        byte[] waveform = new byte[120];                                                         // placeholder LUTs, 8 x 15 bytes → byte[]
        var epd = new Il0376fMinimal(connection, waveform);                                             // construct driver, (connection, waveform) → Il0376fMinimal
        epd.clear(Il0376fMinimal.WHITE);                                                         // fill framebuffer, (color=WHITE) → void
        epd.setPixel(10, 10, Il0376fMinimal.BLACK);                                              // set one pixel, (x, y, color=BLACK) → void
        for (int x = 20; x < 120; x++) epd.setPixel(x, 40, Il0376fMinimal.BLACK);                  // set one pixel, (x, y, color=BLACK) → void
        epd.show();                                                                              // refresh panel (tens of seconds), () → void
        epd.sleep();                                                                             // power off the controller, () → void
        connection.close();
    }
}
