///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.DisplayConnection;
import it.uhde.periph.connection.PollingInputPin;
import it.uhde.periph.connection.SysfsOutputPin;
import it.uhde.periph.connection.WireMode;
import it.uhde.periph.chips.display.IL3820Minimal;

// IL3820 minimal example: IL3820 e-paper panel (128 x 296, believed) on a Raspberry Pi.
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17, BUSY=GPIO24.
// CS# is framed by the kernel spidev driver, so it is released between a command and its data.
// Each refresh blocks for several seconds.

public class Minimal {
    public static void main(String[] args) throws Exception {
        var dc = new SysfsOutputPin(25);                                                         // create D/C# pin, (gpio=25) → OutputPin
        var res = new SysfsOutputPin(17);                                                        // create RES# pin, (gpio=17) → OutputPin
        var busy = new PollingInputPin("/dev/gpiochip0", 24);                                    // create BUSY pin, (chip, line=24) → InputPin
        var connection = DisplayConnection.hardware(0, 0, 4000000, dc, res, busy, WireMode.SIMPLEX)
            .withResetTiming(10000, 10);                                                         // open display connection, (bus, device, speedHz, dc, res, busy, wireMode), reset (pulseUs µs, settleMs ms)
        var epd = new IL3820Minimal(connection, 128, 296, 30000L);                              // construct driver, (connection, width=240, height=320, busyTimeoutMs=30000 ms) → IL3820Minimal
        epd.clear(IL3820Minimal.WHITE);                                                         // fill framebuffer, (color=WHITE) → void
        epd.setPixel(10, 10, IL3820Minimal.BLACK);                                              // set one pixel, (x, y, color=BLACK) → void
        for (int x = 20; x < 120; x++) epd.setPixel(x, 40, IL3820Minimal.BLACK);                  // set one pixel, (x, y, color=BLACK) → void
        epd.show();                                                                              // refresh panel (several seconds), () → void
        epd.sleep();                                                                             // enter deep sleep, () → void
        connection.close();
    }
}
