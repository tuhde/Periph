// IL3820 complete example: IL3820 e-paper panel (128 x 296, believed) on a Raspberry Pi.
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17, BUSY=GPIO24.
// CS# is framed by the kernel spidev driver, so it is released between a command and its data.
'use strict';
const { Default } = require('opengpio');
const { DisplayConnection } = require('../../../src/connection/display');
const { GpioOutputPin } = require('../../../src/connection/output_pin');
const { PollingInputPin } = require('../../../src/connection/input_pin');
const { IL3820Full, BLACK, WHITE } = require('../../../src/chips/display/il3820');

const dc   = new GpioOutputPin(Default.output({ chip: 0, line: 25 }));   // Create D/C# pin, (chip, line=25) → OutputPin
const res  = new GpioOutputPin(Default.output({ chip: 0, line: 17 }));   // Create RES# pin, (chip, line=17) → OutputPin
const busyIn = Default.input({ chip: 0, line: 24 });
const busy = new PollingInputPin(() => (busyIn.value ? 1 : 0), 1000);    // Create BUSY pin, (chip, line=24) → InputPin
const connection = new DisplayConnection({ busNumber: 0, deviceNumber: 0, dc, res, busy,
    resetPulseUs: 10000 });                                              // Create display connection, (busNumber, deviceNumber, dc, res, busy, resetPulseUs=200 µs)
const epd = new IL3820Full(connection, { width: 128, height: 296 }); // Create IL3820 driver, (connection, {width=240, height=320, busyTimeoutMs=30000 ms})

(async () => {
    await epd.ready();
    epd.clear(WHITE);                                                    // Fill framebuffer, (color=WHITE)
                                                                         // whole framebuffer white
    epd.setPixel(5, 5, BLACK);                                           // Set one pixel, (x, y, color=BLACK)
                                                                         // clears the bit for that pixel
    epd.drawRect(20, 20, 80, 60, BLACK, true);                          // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
                                                                         // filled black block
    epd.drawLine(0, 0, 127, 295, BLACK);                                 // Draw line, (x0, y0, x1, y1, color=BLACK)
                                                                         // Bresenham diagonal
    epd.blit(100, 20, [0xFF, 0x81, 0x81, 0xFF], 8, 4);                   // Copy 1-bpp bitmap, (x, y, data, w, h, color=BLACK)
                                                                         // 8 x 4 box, MSB first
    const colour = epd.getPixel(30, 30);                                 // Read framebuffer pixel, (x, y) → number
                                                                         // BLACK here
    await epd.setFlip(false, false);                                     // Mirror output, (horizontal, vertical) → Promise<void>
                                                                         // data entry X+/Y+, the default orientation
    epd.setTemperature(25.0);                                            // Set OTP waveform temperature, (celsius °C)
                                                                         // host value, written to the temperature register (0x1A) before each update
    await epd.show();                                                    // Refresh panel, () → Promise<void>
                                                                         // writes both planes, updates, waits for BUSY
    epd.drawRect(40, 40, 80, 40, BLACK, true);                           // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
                                                                         // changes the framebuffer only
    await epd.showRegion(40, 40, 80, 40);                                // Write a RAM window and refresh, (x, y, w, h) → Promise<void>
                                                                         // less SPI traffic, same refresh time
    await epd.refresh();                                                 // Update from RAM, () → Promise<void>
                                                                         // re-runs the update without writing RAM
    await epd.waitBusy(1000);                                            // Wait for BUSY low, (timeoutMs=30000 ms) → Promise<void>
                                                                         // rejects when BUSY stays high

    // The settings below are not followed by a refresh: voltages and waveforms are
    // panel specific, and wake() restores the initialisation values.
    await epd.setGateScan(false, false, false);                          // Set gate scan order, (gd, sm, tb, start=0)
                                                                         // driver output control B[2:0] = 0
    await epd.setGateVoltage(22.0, -20.0);                               // Set VGH and VGL, (vgh 15–22 V, vgl -15 – -20 V)
                                                                         // the power-on values, 0.5 V steps
    await epd.setSourceVoltage(15.0);                                    // Set VSH = -VSL, (volts 10–17 V)
                                                                         // the power-on value
    await epd.setVcom(0x55);                                             // Set VCOM, (code)
                                                                         // raw register value, the datasheet has no code table
    await epd.setBorder(0x33);                                           // Set border waveform, (value)
                                                                         // border stays in the white state
    await epd.setSoftStart(0xCF, 0xCE, 0x8D);                            // Set booster soft start, (a, b, c)
                                                                         // the power-on values
    await epd.useExternalSensor(false);                                  // Select temperature source, (enabled)
                                                                         // false: host temperature; true: I2C sensor on TSCL/TSDA (0x1D)
    await epd.setInitialDisplay(true);                                   // Include the initial display stage, (enabled)
                                                                         // true: full-screen flash first (0xFF); false: differential update (0xF7)
    await epd.setInitialUpdate(1, false, 0);                             // Display update control 1, (option 0–3, bypass=false, bypassValue=0)
                                                                         // power-on value: GS0 -> GS1
    await epd.setFrameTiming(2, 8);                                       // Set frame timing, (dummyLines, gateWidth)
                                                                         // power-on values
    await epd.setNonOverlap(10);                                         // Set gate/source non-overlap, (clocks 4–28)
                                                                         // power-on value
    await epd.useOtpWaveform();                                          // Use the OTP waveform, ()
                                                                         // back to the waveform selected by the temperature
    await epd.writeLut(Buffer.alloc(30));                                // Load a user waveform, (lut 30 bytes)
                                                                         // placeholder: use the panel maker's table
    await epd.sendCommand(0xFF);                                         // Send raw command, (command, data=[])
                                                                         // NOP
    await epd.sleep();                                                   // Enter deep sleep (RAM lost), () → Promise<void>
                                                                         // RAM content is lost
    await epd.wake();                                                    // Reset and re-initialise, () → Promise<void>
                                                                         // framebuffer kept, OTP waveform restored
    await epd.sleep();                                                   // Enter deep sleep (RAM lost), () → Promise<void>
                                                                         // leave the controller powered down
    console.log('colour', colour, 'size', epd.width, 'x', epd.height);
    connection.close();
    process.exit(0);
})().catch((e) => { console.error(e); process.exit(1); });
