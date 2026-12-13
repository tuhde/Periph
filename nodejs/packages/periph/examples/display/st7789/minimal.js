// ST7789 minimal example: 240 x 320 IPS TFT module on a Raspberry Pi (Node.js).
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RES=GPIO17, BL=GPIO24.
'use strict';
const { Default } = require('opengpio');
const { DisplayConnection } = require('../../../src/connection/display');
const { GpioOutputPin } = require('../../../src/connection/output_pin');
const { ST7789Minimal, WHITE, RED, BLUE, color565 } = require('../../../src/chips/display/st7789');

const dc   = new GpioOutputPin(Default.output({ chip: 0, line: 25 }));   // Create D/C# pin, (chip, line=25) → OutputPin
const res  = new GpioOutputPin(Default.output({ chip: 0, line: 17 }));   // Create RES# pin, (chip, line=17) → OutputPin
const bl   = new GpioOutputPin(Default.output({ chip: 0, line: 24 }));   // Create backlight pin, (chip, line=24) → OutputPin
const connection = new DisplayConnection({ busNumber: 0, deviceNumber: 0, dc, res, bl, maxSpeedHz: 32000000 }); // Create display connection, (busNumber, deviceNumber, dc, res, bl, maxSpeedHz)
const tft = new ST7789Minimal(connection);                              // Create ST7789 driver, (connection, {width=240, height=320, xOffset, yOffset, rotation=0, invert=true, bgr=false})

(async () => {
    await tft.ready();
    await tft.fill(BLUE);                                                // Fill screen, (color) → Promise<void>
    await tft.fillRect(20, 20, 100, 60, RED);                            // Fill rectangle, (x, y, w, h, color) → Promise<void>
    await tft.drawPixel(120, 160, WHITE);                                // Set one pixel, (x, y, color) → Promise<void>
    for (let n = 0; n < 256; n += 8) {
        const color = color565(n, 255 - n, 128);                         // Pack RGB888, (r, g, b) → number RGB565
        await tft.fillRect(20, 100, 200, 40, color);                     // Fill rectangle, (x, y, w, h, color) → Promise<void>
        await new Promise((r) => setTimeout(r, 50));
    }
    connection.close();
    process.exit(0);
})().catch((e) => { console.error(e); process.exit(1); });
