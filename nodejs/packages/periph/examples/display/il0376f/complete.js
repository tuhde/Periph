// IL0376F complete example: every Full method, 200 x 300 B/W e-paper panel on a Raspberry Pi.
// Wiring: DIN=GPIO10, CLK=GPIO11, CS=GPIO8, DC=GPIO25, RST=GPIO17, BUSY=GPIO24. The read* calls
// need DOUT: spi-device has no 3-wire mode, so join DIN and DOUT through a ~1 kOhm resistor to MISO
// (GPIO9) and use HALF_DUPLEX_PIN. Each refresh takes tens of seconds.
'use strict';
const { Default } = require('opengpio');
const { DisplayConnection, WireMode } = require('../../../src/connection/display');
const { GpioOutputPin } = require('../../../src/connection/output_pin');
const { PollingInputPin } = require('../../../src/connection/input_pin');
const { IL0376FFull, BLACK, WHITE, MODE_KWR, GRAY1, RED } = require('../../../src/chips/display/il0376f');

// The chip has no OTP waveform: WAVEFORM must be the module vendor's eight 15-byte LUTs (0x20..0x27).
// This all-zero placeholder drives nothing; replace it before expecting a picture.
const WAVEFORM = Buffer.alloc(120);

const dc   = new GpioOutputPin(Default.output({ chip: 0, line: 25 }));   // Create D/C# pin, (chip, line=25) → OutputPin
const res  = new GpioOutputPin(Default.output({ chip: 0, line: 17 }));   // Create RES# pin, (chip, line=17) → OutputPin
const busyIn = Default.input({ chip: 0, line: 24 });
const busy = new PollingInputPin(() => (busyIn.value ? 1 : 0), 1000);    // Create BUSY_N pin, (chip, line=24) → InputPin
const connection = new DisplayConnection({
    busNumber: 0, deviceNumber: 0, maxSpeedHz: 1000000, dc, res, busy,
    wireMode: WireMode.HALF_DUPLEX_PIN,
});                                                                      // Create display connection, ({busNumber, deviceNumber, maxSpeedHz, dc, res, busy, wireMode})
const epd = new IL0376FFull(connection, WAVEFORM);                        // Create IL0376F driver, (connection, waveform, {width=200, height=300, busyTimeoutMs=30000})
                                                                         // reset, PSR 0xDF (K/W), PWR, TRES, CDI 0x17, TSE, the eight LUTs; panel unchanged until show()

(async () => {
    await epd.ready();
    epd.clear(WHITE);                                                    // Fill framebuffer, (color=WHITE)
                                                                         // framebuffer set to white
    epd.setPixel(5, 5, BLACK);                                           // Set one pixel, (x, y, color=BLACK)
                                                                         // clears the framebuffer bit for that pixel
    epd.drawRect(20, 20, 100, 60, GRAY1, true);                          // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
                                                                         // filled Gray1 block (BLACK, GRAY1, GRAY2, WHITE)
    epd.drawLine(0, 0, 199, 299, BLACK);                                 // Draw line, (x0, y0, x1, y1, color=BLACK)
                                                                         // Bresenham diagonal
    epd.blit(150, 20, [0xFF, 0x81, 0x81, 0xFF], 8, 4);                   // Copy 1-bpp bitmap, (x, y, data, w, h, color=BLACK)
                                                                         // 8 x 4 box, MSB first
    const colour = epd.getPixel(30, 30);                                 // Read framebuffer pixel, (x, y) → number colour
                                                                         // GRAY1 here
    await epd.setMode(MODE_KWR);                                         // Select pixel mode, (mode=MODE_KW)
                                                                         // PSR.KWR cleared: LUT1 + LUT2, RED becomes available
    epd.drawRect(20, 100, 60, 20, RED, true);                            // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
                                                                         // red plane allocated, white under the red pixels
    await epd.setFlip(false, false);                                     // Mirror output, (horizontal, vertical)
                                                                         // PSR.SHL / UD at power-on values
    await epd.setPower(3, 20, 4.0, -4.0);                                // Set power, (rvshls 0-3, vgh=20 V, vdps=4.0 V, vdns=-4.0 V)
                                                                         // PWR: +-15 V sources, 20 V gate, red levels +-4 V
    await epd.setFrameRate(50);                                          // Set frame rate, (hz) → nearest PLL M/N value
                                                                         // M5/N2, the power-on 50 Hz
    await epd.setSoftStart(0x0F, 0x0E, 0x0D);                            // Set booster soft start, (a, b, c)
                                                                         // power-on BTST phases
    await epd.setInterval(7);                                            // Set VCOM/data interval, (cdi 0–15, borderFloating=false, ddx=1)
                                                                         // keeps DDX = 1 so the framebuffer mapping holds
    await epd.setTemperatureSensor(true);                                // Select temperature sensor, (external)
                                                                         // TSE 0x80: external LM75 (the initialisation default)
    await epd.setWaveform(WAVEFORM);                                     // Replace the eight LUTs, (waveform)
                                                                         // writes 0x20..0x27 again
    const status = await epd.readStatus();                               // Read FLG, () → number bitfield
                                                                         // needs DOUT wired (half-duplex)
    const temperature = await epd.readTemperature();                     // Read sensor, () → number °C
                                                                         // external LM75 value, D[10:0] / 8
    const revision = await epd.readRevision();                           // Read REV, () → number
                                                                         // one revision byte
    const lowPower = await epd.readLowPower();                           // Read LPD, () → boolean
                                                                         // true when VDD < 2.5 V
    const vcom = await epd.readVcom();                                   // Read measured VCOM, () → number V
                                                                         // -0.1 V x VV[5:0]
    await epd.show();                                                    // Refresh panel, () → Promise<void>
                                                                         // DTM1, DTM2, PON, DRF, POF; blocks until BUSY_N is high
    const ready = await epd.waitBusy(1000);                              // Wait for BUSY_N high, (timeoutMs) → boolean
                                                                         // true when the controller is idle
    await epd.sendCommand(0x50, [0x17]);                                 // Send raw command, (command, data=[])
                                                                         // rewrites CDI with its power-on value
    await epd.sleep();                                                   // Power off, () → Promise<void>
    await epd.wake();                                                    // Reset and re-initialise, () → Promise<void>
                                                                         // LUTs rewritten, framebuffer kept
    console.log({ colour, status, temperature, revision, lowPower, vcom, ready });
    connection.close();
    console.log('===DONE: 0 passed, 0 failed===');
    process.exit(0);
})().catch((e) => { console.error(e); process.exit(1); });
