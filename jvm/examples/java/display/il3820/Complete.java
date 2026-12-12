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
import it.uhde.periph.chips.display.IL3820Full;

// IL3820 complete example: IL3820 e-paper panel (128 x 296, believed) on a Raspberry Pi.
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17, BUSY=GPIO24.
// CS# is framed by the kernel spidev driver, so it is released between a command and its data.
// Each refresh blocks for several seconds.

public class Complete {
    public static void main(String[] args) throws Exception {
        var dc = new SysfsOutputPin(25);                                                         // create D/C# pin, (gpio=25) → OutputPin
        var res = new SysfsOutputPin(17);                                                        // create RES# pin, (gpio=17) → OutputPin
        var busy = new PollingInputPin("/dev/gpiochip0", 24);                                    // create BUSY pin, (chip, line=24) → InputPin
        var connection = DisplayConnection.hardware(0, 0, 4000000, dc, res, busy, WireMode.SIMPLEX)
            .withResetTiming(10000, 10);                                                         // open display connection, (bus, device, speedHz, dc, res, busy, wireMode), reset (pulseUs µs, settleMs ms)
        var epd = new IL3820Full(connection, 128, 296, 30000L);                                 // construct driver, (connection, width=240, height=320, busyTimeoutMs=30000 ms) → IL3820Full
        epd.clear(IL3820Minimal.WHITE);                                                         // fill framebuffer, (color=WHITE) → void
        // whole framebuffer white
        epd.setPixel(5, 5, IL3820Minimal.BLACK);                                                // set one pixel, (x, y, color=BLACK) → void
        // clears the bit for that pixel
        epd.drawRect(20, 20, 80, 60, IL3820Minimal.BLACK, true);                                 // draw rectangle, (x, y, w, h, color, fill) → void
        // filled black block
        epd.drawLine(0, 0, 127, 295, IL3820Minimal.BLACK);                                      // draw line, (x0, y0, x1, y1, color) → void
        // Bresenham diagonal
        epd.blit(100, 20, new byte[] {(byte) 0xFF, (byte) 0x81, (byte) 0x81, (byte) 0xFF}, 8, 4, IL3820Minimal.BLACK); // copy 1-bpp bitmap, (x, y, data, w, h, color) → void
        // 8 x 4 box, MSB first
        var colour = epd.getPixel(30, 30);                                                       // read framebuffer pixel, (x, y) → int
        // red here
        epd.setFlip(false, false);                                                               // mirror output, (horizontal, vertical) → void
        // data entry X+/Y+, the default orientation
        epd.setTemperature(25.0);                                                                 // set OTP waveform temperature, (celsius °C) → void
        // host value, written to the temperature register (0x1A) before each update
        epd.show();                                                                              // refresh panel, () → void
        // writes both planes, updates, waits for BUSY
        epd.drawRect(40, 40, 80, 40, IL3820Minimal.BLACK, true);                                // draw rectangle, (x, y, w, h, color, fill) → void
        // changes the framebuffer only
        epd.showRegion(40, 40, 80, 40);                                                          // write a RAM window and refresh, (x, y, w, h) → void
        // less SPI traffic, same refresh time
        epd.refresh();                                                                           // update from RAM, () → void
        // re-runs the update without writing RAM
        epd.waitBusy(1000L);                                                                     // wait for BUSY low, (timeoutMs ms) → void
        // throws when BUSY stays high

        // The settings below are not followed by a refresh: voltages and waveforms are
        // panel specific, and wake() restores the initialisation values.
        epd.setGateScan(false, false, false);                                                    // set gate scan order, (gd, sm, tb, start=0) → void
        // driver output control B[2:0] = 0
        epd.setGateVoltage(22.0, -20.0);                                                                // set VGH and VGL, (vgh 15–22 V, vgl -15 – -20 V) → void
        // the power-on values, 0.5 V steps
        epd.setSourceVoltage(15.0);                                                  // set VSH = -VSL, (volts 10–17 V) → void
        // the power-on values
        epd.setVcom(0x55);                                                                       // set VCOM, (code) → void
        // raw register value, the datasheet has no code table
        epd.setBorder(0x33);                                                                     // set border waveform, (value) → void
        // border stays in the white state
        epd.setSoftStart(0xCF, 0xCE, 0x8D);                                                // set booster soft start, (a, b, c) → void
        // the power-on values
        epd.useExternalSensor(false);                                                            // select temperature source, (enabled) → void
        // false: host temperature; true: I2C sensor on TSCL/TSDA (0x1D)
        epd.setInitialDisplay(true);   // include the initial display stage, (enabled) → void
        // true: full-screen flash first (0xFF); false: differential update (0xF7)
        epd.setInitialUpdate(1, false, 0);   // display update control 1, (option 0–3, bypass, bypassValue) → void
        // power-on value: GS0 -> GS1
        epd.setFrameTiming(2, 8);                                                              // set frame timing, (dummyLines, gateWidth) → void
        // power-on values
        epd.setNonOverlap(10);   // set gate/source non-overlap, (clocks 4–28) → void
        // power-on value
        epd.useOtpWaveform();                                                                    // use the OTP waveform, () → void
        // back to the waveform selected by the temperature
        epd.writeLut(new byte[30]);                                                             // load a user waveform, (lut 30 bytes) → void
        // placeholder: use the panel maker's table
        epd.sendCommand(0xFF, new byte[0]);                                                      // send raw command, (cmd, data) → void
        // NOP
        epd.sleep();                                                                        // enter deep sleep (RAM lost), () → void
        // RAM content is lost
        epd.wake();                                                                              // reset and re-initialise, () → void
        // framebuffer kept, OTP waveform restored
        epd.sleep();                                                                         // enter deep sleep (RAM lost), () → void
        // leave the controller powered down
        System.out.println("colour " + colour);
        connection.close();
    }
}
