///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.DisplayConnection;
import it.uhde.periph.connection.PollingInputPin;
import it.uhde.periph.connection.SysfsOutputPin;
import it.uhde.periph.connection.WireMode;
import it.uhde.periph.chips.display.SSD1675AMinimal;
import it.uhde.periph.chips.display.SSD1675AFull;

// SSD1675A complete example: SSD1675A / IL3897 e-paper panel (160 x 296) on a Raspberry Pi.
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
        var epd = new SSD1675AFull(connection, 160, 296, 30000L);                                 // construct driver, (connection, width=160, height=296, busyTimeoutMs=30000 ms) → SSD1675AFull
        epd.clear(SSD1675AMinimal.WHITE);                                                         // fill framebuffer, (color=WHITE) → void
        // B/W plane white, red plane empty
        epd.setPixel(5, 5, SSD1675AMinimal.BLACK);                                                // set one pixel, (x, y, color=BLACK) → void
        // clears the B/W bit for that pixel
        epd.drawRect(20, 20, 100, 60, SSD1675AMinimal.RED, true);                                 // draw rectangle, (x, y, w, h, color, fill) → void
        // filled red block, allocates the red plane
        epd.drawLine(0, 0, 159, 295, SSD1675AMinimal.BLACK);                                      // draw line, (x0, y0, x1, y1, color) → void
        // Bresenham diagonal
        epd.blit(130, 20, new byte[] {(byte) 0xFF, (byte) 0x81, (byte) 0x81, (byte) 0xFF}, 8, 4, SSD1675AMinimal.BLACK); // copy 1-bpp bitmap, (x, y, data, w, h, color) → void
        // 8 x 4 box, MSB first
        var colour = epd.getPixel(30, 30);                                                       // read framebuffer pixel, (x, y) → int
        // red here
        epd.setFlip(false, false);                                                               // mirror output, (horizontal, vertical) → void
        // data entry X+/Y+, the default orientation
        epd.setTemperature(25.0);                                                                 // set OTP waveform temperature, (celsius °C) → void
        // host value, written to the temperature register (0x1A) before each update
        epd.show();                                                                              // refresh panel, () → void
        // writes both planes, updates, waits for BUSY
        epd.drawRect(40, 40, 80, 40, SSD1675AMinimal.BLACK, true);                                // draw rectangle, (x, y, w, h, color, fill) → void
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
        epd.setGateVoltage(21.0);                                                                // set VGH, (volts 10–21 V) → void
        // 0.5 V steps
        epd.setSourceVoltage(15.0, 5.0, -15.0);                                                  // set source voltages, (vsh1 V, vsh2 V, vsl V) → void
        // the power-on values
        epd.setVcom(-2.0);                                                                       // set VCOM, (volts -0.2 – -3.0 V) → void
        // 0.1 V steps
        epd.setBorder(0x05);                                                                     // set border waveform, (value) → void
        // border follows the white LUT
        epd.setSoftStart(0x8B, 0x9C, 0x96, 0x0F);                                                // set booster soft start, (a, b, c, d) → void
        // the power-on values
        epd.useExternalSensor(false);                                                            // select temperature source, (enabled) → void
        // false: host temperature; true: I2C sensor on TSCL/TSDA
        epd.setFrameTiming(48, 10);                                                              // set frame timing, (dummyLines, gateWidth) → void
        // power-on values: 50 Hz at 296 lines
        epd.useOtpWaveform();                                                                    // use the OTP waveform, () → void
        // back to the waveform selected by the temperature
        epd.writeLut(new byte[70]);                                                             // load a user waveform, (lut 70 or 76 bytes) → void
        // placeholder: use the panel maker's table
        epd.sendCommand(0x7F, new byte[0]);                                                      // send raw command, (cmd, data) → void
        // NOP
        epd.sleep(false);                                                                        // enter deep sleep, (retainRam) → void
        // mode 2: RAM content is lost
        epd.wake();                                                                              // reset and re-initialise, () → void
        // framebuffer kept, OTP waveform restored
        epd.sleep(true);                                                                         // enter deep sleep, (retainRam) → void
        // leave the controller powered down
        System.out.println("colour " + colour);
        connection.close();
    }
}
