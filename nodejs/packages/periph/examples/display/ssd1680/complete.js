// SSD1680 complete example: Waveshare 2.7inch e-Paper (B) V2 (176 x 264) on a Raspberry Pi.
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17, BUSY=GPIO24.
// CS# is framed by the kernel spidev driver, so it is released between a command and its data.
'use strict';
const { Default } = require('opengpio');
const { DisplayConnection } = require('../../../src/connection/display');
const { GpioOutputPin } = require('../../../src/connection/output_pin');
const { PollingInputPin } = require('../../../src/connection/input_pin');
const { SSD1680Full, BLACK, WHITE, RED, MODE_COLOR } = require('../../../src/chips/display/ssd1680');

const dc   = new GpioOutputPin(Default.output({ chip: 0, line: 25 }));   // Create D/C# pin, (chip, line=25) → OutputPin
const res  = new GpioOutputPin(Default.output({ chip: 0, line: 17 }));   // Create RES# pin, (chip, line=17) → OutputPin
const busyIn = Default.input({ chip: 0, line: 24 });
const busy = new PollingInputPin(() => (busyIn.value ? 1 : 0), 1000);    // Create BUSY pin, (chip, line=24) → InputPin
const connection = new DisplayConnection({ busNumber: 0, deviceNumber: 0, dc, res, busy,
    resetPulseUs: 10000 });                                              // Create display connection, (busNumber, deviceNumber, dc, res, busy, resetPulseUs=200 µs)
const epd = new SSD1680Full(connection, { height: 264 });                // Create SSD1680 driver, (connection, {width=176, height=296, busyTimeoutMs=30000 ms})

(async () => {
    await epd.ready();
    epd.clear(WHITE);                                                    // Fill framebuffer, (color=WHITE)
                                                                         // B/W plane white, red plane empty
    epd.setPixel(5, 5, BLACK);                                           // Set one pixel, (x, y, color=BLACK)
                                                                         // clears the B/W bit for that pixel
    epd.drawRect(20, 20, 100, 60, RED, true);                            // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
                                                                         // filled red block, allocates the red plane
    epd.drawLine(0, 0, 175, 263, BLACK);                                 // Draw line, (x0, y0, x1, y1, color=BLACK)
                                                                         // Bresenham diagonal
    epd.blit(130, 20, [0xFF, 0x81, 0x81, 0xFF], 8, 4);                   // Copy 1-bpp bitmap, (x, y, data, w, h, color=BLACK)
                                                                         // 8 x 4 box, MSB first
    const colour = epd.getPixel(30, 30);                                 // Read framebuffer pixel, (x, y) → number
                                                                         // RED here
    await epd.setFlip(false, false);                                     // Mirror output, (horizontal, vertical) → Promise<void>
                                                                         // data entry X+/Y+, the default orientation
    epd.setUpdateMode(MODE_COLOR);                                       // Select update mode, (mode)
                                                                         // three-colour waveform, sequence 0xF7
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
    await epd.setGateScan(false, false, false);                          // Set gate scan order, (gd, sm, tb)
                                                                         // driver output control B[2:0] = 0
    await epd.setGateVoltage(20.0);                                      // Set VGH, (volts 10–20 V)
                                                                         // 0.5 V steps
    await epd.setSourceVoltage(15.0, 5.0, -15.0);                        // Set source voltages, (vsh1 V, vsh2 V, vsl V)
                                                                         // the power-on values
    await epd.setVcom(-2.0);                                             // Set VCOM, (volts -0.2 – -3.0 V)
                                                                         // 0.1 V steps
    await epd.setBorder(0x05);                                           // Set border waveform, (value)
                                                                         // border follows the white LUT
    await epd.setSoftStart(0x8B, 0x9C, 0x96, 0x0F);                      // Set booster soft start, (a, b, c, d)
                                                                         // the power-on values
    await epd.setTemperatureSensor(true);                                // Select temperature sensor, (internal)
                                                                         // on-chip sensor
    await epd.writeTemperature(25.0);                                    // Write temperature register, (celsius °C)
                                                                         // 12-bit value, 1/16 °C per LSB
    await epd.setSourceOutputMode(false);                                // Select source range, (narrow)
                                                                         // S0 to S175
    await epd.writeLut(Buffer.alloc(153));                               // Load a user waveform, (lut 153 or 159 bytes)
                                                                         // placeholder: use the panel maker's table
    await epd.sendCommand(0x7F);                                         // Send raw command, (command, data=[])
                                                                         // NOP
    await epd.sleep(false);                                              // Enter deep sleep, (retainRam=true)
                                                                         // mode 2: RAM content is lost
    await epd.wake();                                                    // Reset and re-initialise, () → Promise<void>
                                                                         // framebuffer kept, OTP waveform restored
    await epd.sleep();                                                   // Enter deep sleep, (retainRam=true)
                                                                         // leave the controller powered down
    console.log('colour', colour, 'size', epd.width, 'x', epd.height);
    connection.close();
    process.exit(0);
})().catch((e) => { console.error(e); process.exit(1); });
