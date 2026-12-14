// GC9A01 minimal example: round 240 x 240 TFT module on a Raspberry Pi (Node.js).
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RES=GPIO17, BL=GPIO24.
'use strict';
const { Default } = require('opengpio');
const { DisplayConnection } = require('../../../src/connection/display');
const { GpioOutputPin } = require('../../../src/connection/output_pin');
const { GC9A01Minimal, WHITE, RED, BLUE, color565 } = require('../../../src/chips/display/gc9a01');

const dc   = new GpioOutputPin(Default.output({ chip: 0, line: 25 }));   // Create D/C# pin, (chip, line=25) → OutputPin
const res  = new GpioOutputPin(Default.output({ chip: 0, line: 17 }));   // Create RES# pin, (chip, line=17) → OutputPin
const bl   = new GpioOutputPin(Default.output({ chip: 0, line: 24 }));   // Create backlight pin, (chip, line=24) → OutputPin
const connection = new DisplayConnection({ busNumber: 0, deviceNumber: 0, dc, res, bl, maxSpeedHz: 10000000 }); // Create display connection, (busNumber, deviceNumber, dc, res, bl, maxSpeedHz)
const tft = new GC9A01Minimal(connection);                              // Create GC9A01 driver, (connection, {rotation=0, mirrorX=true, invert=true, bgr=true})

(async () => {
    await tft.ready();
    await tft.fill(BLUE);                                                // Fill screen, (color) → Promise<void>
    await tft.fillRect(70, 50, 100, 60, RED);                            // Fill rectangle, (x, y, w, h, color) → Promise<void>
    await tft.drawPixel(120, 120, WHITE);                                // Set one pixel, (x, y, color) → Promise<void>
    for (let n = 0; n < 256; n += 8) {
        const color = color565(n, 255 - n, 128);                         // Pack RGB888, (r, g, b) → number RGB565
        await tft.fillRect(40, 130, 160, 40, color);                     // Fill rectangle, (x, y, w, h, color) → Promise<void>
        await new Promise((r) => setTimeout(r, 50));
    }
    connection.close();
    process.exit(0);
})().catch((e) => { console.error(e); process.exit(1); });
