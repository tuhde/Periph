// SSD1680 minimal example: Waveshare 2.7inch e-Paper (B) V2 (176 x 264) on a Raspberry Pi.
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17, BUSY=GPIO24.
// CS# is framed by the kernel spidev driver, so it is released between a command and its data.
'use strict';
const { Default } = require('opengpio');
const { DisplayConnection } = require('../../../src/connection/display');
const { GpioOutputPin } = require('../../../src/connection/output_pin');
const { PollingInputPin } = require('../../../src/connection/input_pin');
const { SSD1680Minimal, BLACK, WHITE, RED } = require('../../../src/chips/display/ssd1680');

const dc   = new GpioOutputPin(Default.output({ chip: 0, line: 25 }));   // Create D/C# pin, (chip, line=25) → OutputPin
const res  = new GpioOutputPin(Default.output({ chip: 0, line: 17 }));   // Create RES# pin, (chip, line=17) → OutputPin
const busyIn = Default.input({ chip: 0, line: 24 });
const busy = new PollingInputPin(() => (busyIn.value ? 1 : 0), 1000);    // Create BUSY pin, (chip, line=24) → InputPin
const connection = new DisplayConnection({ busNumber: 0, deviceNumber: 0, dc, res, busy,
    resetPulseUs: 10000 });                                              // Create display connection, (busNumber, deviceNumber, dc, res, busy, resetPulseUs=200 µs)
const epd = new SSD1680Minimal(connection, { height: 264 });             // Create SSD1680 driver, (connection, {width=176, height=296, busyTimeoutMs=30000 ms})

(async () => {
    await epd.ready();
    epd.clear(WHITE);                                                    // Fill framebuffer, (color=WHITE)
    epd.setPixel(10, 10, BLACK);                                         // Set one pixel, (x, y, color=BLACK)
    for (let x = 20; x < 120; x++) epd.setPixel(x, 40, RED);             // Set one pixel, (x, y, color=BLACK)
    await epd.show();                                                    // Refresh panel (several seconds), () → Promise<void>
    await epd.sleep();                                                   // Enter deep sleep, () → Promise<void>
    connection.close();
    process.exit(0);
})().catch((e) => { console.error(e); process.exit(1); });
