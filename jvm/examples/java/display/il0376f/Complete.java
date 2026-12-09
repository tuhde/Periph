///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.DisplayConnection;
import it.uhde.periph.connection.PollingInputPin;
import it.uhde.periph.connection.SysfsOutputPin;
import it.uhde.periph.connection.WireMode;
import it.uhde.periph.chips.display.Il0376fFull;

// IL0376F complete example: 200 x 300 B/W/R e-paper panel on a Raspberry Pi.
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17, BUSY=GPIO24.
// The read* calls need DOUT: join DIN and DOUT through a ~1 kOhm resistor to MISO (GPIO9)
// and use HALF_DUPLEX_PIN. Each refresh takes tens of seconds.

public class Complete {
    public static void main(String[] args) throws Exception {
        var dc = new SysfsOutputPin(25);                                                         // create D/C# pin, (gpio=25) → OutputPin
        var res = new SysfsOutputPin(17);                                                        // create RES# pin, (gpio=17) → OutputPin
        var busy = new PollingInputPin("/dev/gpiochip0", 24);                                    // create BUSY_N pin, (chip, line=24) → InputPin
        var connection = DisplayConnection.hardware(0, 0, 1000000, dc, res, busy, WireMode.HALF_DUPLEX_PIN); // open display connection, (bus, device, speedHz, dc, res, busy, wireMode)
        // Placeholder waveform: all zero does not drive the panel. Replace it with the module vendor's
        // 120-byte LUT set (eight 15-byte tables for commands 0x20..0x27).
        byte[] waveform = new byte[120];                                                         // placeholder LUTs, 8 x 15 bytes → byte[]
        var epd = new Il0376fFull(connection, waveform);                                                   // construct driver, (connection, waveform) → Il0376fFull
        epd.clear(Il0376fFull.WHITE);                                                            // fill framebuffer, (color=WHITE) → void
                                                                                                 // framebuffer set to white
        epd.setPixel(5, 5, Il0376fFull.BLACK);                                                   // set one pixel, (x, y, color=BLACK) → void
                                                                                                 // two bits 00 in the black/white plane
        epd.drawRect(20, 20, 100, 60, Il0376fFull.BLACK, true);                                  // draw rectangle, (x, y, w, h, color, fill) → void
                                                                                                 // filled black block
        epd.drawLine(0, 0, 199, 299, Il0376fFull.BLACK);                                         // draw line, (x0, y0, x1, y1, color) → void
                                                                                                 // Bresenham diagonal
        epd.blit(150, 20, new byte[] {(byte) 0xff, (byte) 0x81, (byte) 0x81, (byte) 0xff}, 8, 4, Il0376fFull.BLACK);// copy 1-bpp bitmap, (x, y, data, w, h, color) → void
                                                                                                 // 8 x 4 box, MSB first
        epd.setMode(Il0376fFull.MODE_KWR);                                                       // select pixel mode, (mode) → void
                                                                                                 // PSR.KWR cleared: RED becomes available and the red plane is allocated
        epd.drawRect(20, 100, 60, 40, Il0376fFull.RED, true);                                    // draw rectangle, (x, y, w, h, color, fill) → void
                                                                                                 // red block (white in the B/W plane + red bit)
        epd.drawRect(100, 100, 40, 40, Il0376fFull.GRAY1, true);                                 // draw rectangle, (x, y, w, h, color, fill) → void
                                                                                                 // light-gray block (DDX = 1: 01)
        int colour = epd.getPixel(30, 30);                                                       // read framebuffer pixel, (x, y) → int colour
                                                                                                 // BLACK here
        epd.setFlip(false, false);                                                               // mirror output, (horizontal, vertical) → void
                                                                                                 // PSR.SHL / UD at power-on values
        epd.setPower(3, 20.0, 4.0, -4.0);                                                        // set power, (rvshls 0-3, vgh V, vdps V, vdns V) → void
                                                                                                 // PWR: +-15 V sources, 20 V gate, +-4 V red levels
        epd.setVcomDc(-1.0);                                                                     // set VCOM_DC, (volts 0 .. -6.3) → void
                                                                                                 // VDCS = 0x0A
        epd.setFrameRate(50);                                                                    // set frame rate, (hz 3..137) → void
                                                                                                 // PLL = 0x2A (power-on value)
        epd.setSoftStart(0x17, 0x17, 0x17);                                                      // set booster soft start, (a, b, c) → void
                                                                                                 // vendor BTST phases
        epd.setInterval(7, false, 1);                                                            // set VCOM/data interval, (cdi 0-15, borderFloating, ddx) → void
                                                                                                 // keeps DDX = 1 so the framebuffer mapping holds
        epd.setTemperatureSensor(true);                                                          // select temperature sensor, (external) → void
                                                                                                 // external LM75 (initialisation default)
        epd.setWaveform(waveform);                                                               // rewrite the eight LUTs, (waveform: 120 bytes) → void
                                                                                                 // use the vendor's LUTs here
        int status = epd.readStatus();                                                           // read FLG, () → int bitfield
                                                                                                 // needs DOUT wired (half-duplex)
        int temperature = epd.readTemperature();                                                 // read sensor, () → int °C
                                                                                                 // external: D[10:0] / 8, signed
        int revision = epd.readRevision();                                                       // read REV, () → int
        double vcom = epd.readVcom();                                                            // read measured VCOM, () → double V
                                                                                                 // -0.1 V x VV[5:0]
        boolean lowPower = epd.readLowPower();                                                   // read LPD, () → boolean
                                                                                                 // true when VDD < 2.5 V
        epd.show();                                                                              // refresh panel, () → void
                                                                                                 // DTM1, DTM2, PON, DRF, POF; takes tens of seconds
        boolean ready = epd.waitBusy(1000);                                                      // wait for BUSY_N high, (timeoutMs) → boolean
                                                                                                 // true when the controller is idle
        epd.sendCommand(0x50, new byte[] {(byte) 0x17});                                         // send raw command, (command, data) → void
                                                                                                 // rewrites CDI with its power-on value
        epd.sleep();                                                                             // power off the controller, () → void
        epd.wake();                                                                              // reset and re-initialise (LUTs rewritten), () → void
                                                                                                 // framebuffer is kept
        System.out.println("colour=" + colour + " status=" + status + " temperature=" + temperature + " revision=" + revision + " vcom=" + vcom + " lowPower=" + lowPower + " ready=" + ready);
        connection.close();
        System.out.println("===DONE: 0 passed, 0 failed===");
    }
}
