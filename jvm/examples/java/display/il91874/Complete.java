///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.DisplayConnection;
import it.uhde.periph.connection.PollingInputPin;
import it.uhde.periph.connection.SysfsOutputPin;
import it.uhde.periph.connection.WireMode;
import it.uhde.periph.chips.display.Il91874Full;

// IL91874 complete example: 320 x 300 B/W e-paper panel on a Raspberry Pi.
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17, BUSY=GPIO24.
// The read* calls need DOUT: join DIN and DOUT through a ~1 kOhm resistor to MISO (GPIO9)
// and use HALF_DUPLEX_PIN. Each refresh takes tens of seconds.

public class Complete {
    public static void main(String[] args) throws Exception {
        var dc = new SysfsOutputPin(25);                                                         // create D/C# pin, (gpio=25) → OutputPin
        var res = new SysfsOutputPin(17);                                                        // create RES# pin, (gpio=17) → OutputPin
        var busy = new PollingInputPin("/dev/gpiochip0", 24);                                    // create BUSY_N pin, (chip, line=24) → InputPin
        var connection = DisplayConnection.hardware(0, 0, 1000000, dc, res, busy, WireMode.HALF_DUPLEX_PIN); // open display connection, (bus, device, speedHz, dc, res, busy, wireMode)
        var epd = new Il91874Full(connection);                                                   // construct driver, (connection) → Il91874Full
        epd.clear(Il91874Full.WHITE);                                                            // fill framebuffer, (color=WHITE) → void
                                                                                                 // framebuffer set to white
        epd.setPixel(5, 5, Il91874Full.BLACK);                                                   // set one pixel, (x, y, color=BLACK) → void
                                                                                                 // clears the framebuffer bit for that pixel
        epd.drawRect(20, 20, 100, 60, Il91874Full.BLACK, true);                                    // draw rectangle, (x, y, w, h, color, fill) → void
                                                                                                 // filled black block
        epd.drawLine(0, 0, 319, 299, Il91874Full.BLACK);                                         // draw line, (x0, y0, x1, y1, color) → void
                                                                                                 // Bresenham diagonal
        epd.blit(150, 20, new byte[] {(byte) 0xff, (byte) 0x81, (byte) 0x81, (byte) 0xff}, 8, 4, Il91874Full.BLACK); // copy 1-bpp bitmap, (x, y, data, w, h, color) → void
                                                                                                 // 8 x 4 box, MSB first
        int colour = epd.getPixel(30, 30);                                                       // read framebuffer pixel, (x, y) → int colour
                                                                                                 // BLACK here
        epd.setMode(Il91874Full.MODE_KW);                                                       // select pixel mode, (mode) → void
                                                                                                 // PSR.BWR set: black/white (MODE_KWR adds the red plane)
        epd.setFlip(false, false);                                                               // mirror output, (horizontal, vertical) → void
                                                                                                 // PSR.SHL / UD at power-on values
        epd.setPower(10.0, 10.0, 3.0, 16.0);                                                    // set source/gate power, (vsh V, vsl V, vshr V, vgh V) → void
                                                                                                 // PWR: +-10 V sources, +-16 V gates
        epd.setOsc(0, 60);                                                                    // set oscillator, (sel_div 0–3, sel_f 0–63) → void
                                                                                                 // power-on value 0x3C = 76.29 Hz
        epd.setSoftStart(0x17, 0x17, 0x17);                                                      // set booster soft start, (a, b, c) → void
                                                                                                 // vendor BTST phases
        epd.setPowerOffDelays(5, 10, 40);                                                      // set power-off delays, (vsh_ms, vsl_ms, vshr_ms: 5/10/20/40) → void
                                                                                                 // PFS: VSH 5 ms, VSL 10 ms, VSHR 40 ms
        epd.setInterval(7, 2, 1);                                                                // set VCOM/data interval, (cdi 0–15, border, polarity) → void
                                                                                                 // keeps DDX = 01 so the framebuffer mapping holds
        epd.setTemperatureSensor(false, 0);                                                      // select temperature sensor, (external, offset -7..7 °C) → void
                                                                                                 // internal sensor, no offset
        int status = epd.readStatus();                                                           // read FLG, () → int bitfield
                                                                                                 // needs DOUT wired (half-duplex)
        int temperature = epd.readTemperature();                                                 // read sensor, () → int °C
                                                                                                 // signed internal temperature
        int revision = epd.readRevision();                                                // read REV, () → int LUT_REV
                                                                                                 // LUT_REV
        epd.show();                                                                              // refresh panel, () → void
                                                                                                 // DTM1 (OLD), DTM2 (NEW), PON, DRF, POF; takes tens of seconds
        epd.drawRect(40, 100, 80, 40, Il91874Full.BLACK, true);                                  // draw rectangle, (x, y, w, h, color, fill) → void
        epd.showRegion(40, 100, 80, 40);                                                         // refresh a window, (x, y, w, h, dataFollowVcom=false) → void
                                                                                                 // PDTM1/PDTM2 + PDRF: only the window is written and refreshed
        boolean ready = epd.waitBusy(1000);                                                      // wait for BUSY_N high, (timeoutMs) → boolean
                                                                                                 // true when the controller is idle
        epd.sendCommand(0x50, new byte[] {(byte) 0x97});                                         // send raw command, (command, data) → void
                                                                                                 // rewrites CDI with its B/W value
        epd.sleep();                                                                             // enter deep sleep, () → void
        epd.wake();                                                                              // reset and re-initialise, () → void
                                                                                                 // framebuffer is kept
        System.out.println("colour=" + colour + " status=" + status + " temperature=" + temperature + " revision=" + revision + " ready=" + ready);
        connection.close();
        System.out.println("===DONE: 0 passed, 0 failed===");
    }
}
