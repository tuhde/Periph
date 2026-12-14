// PCD8544 minimal example: 84 x 48 Nokia 5110 LCD module on a Raspberry Pi (Node.js).
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CE=GPIO8 (CE0), DC=GPIO25, RST=GPIO17.
// Minimal use: a border and a diagonal on the 84 x 48 panel.
'use strict';
const { Default } = require('opengpio');
const { DisplayConnection } = require('../../../src/connection/display');
const { GpioOutputPin } = require('../../../src/connection/output_pin');
const { PCD8544Minimal } = require('../../../src/chips/display/pcd8544');

const dc = new GpioOutputPin(Default.output({ chip: 0, line: 25 }));     // Create D/C pin, (chip, line=25) → OutputPin
const res = new GpioOutputPin(Default.output({ chip: 0, line: 17 }));    // Create RES pin, (chip, line=17) → OutputPin
const connection = new DisplayConnection({ busNumber: 0, deviceNumber: 0, dc, res, maxSpeedHz: 4000000 }); // Create display connection, (busNumber, deviceNumber, dc, res, maxSpeedHz)
const lcd = new PCD8544Minimal(connection);                              // Create PCD8544 driver, (connection, contrast=60 0..90, bias=3 0..7, tempCoefficient=0 0..3)

(async () => {
    await lcd.ready();
    lcd.clear();                                                         // Clear framebuffer, () → void
    for (let x = 0; x < 84; x++) {
        lcd.setPixel(x, 0);                                              // Set pixel, (x 0..83, y 0..47, on=true) → void
        lcd.setPixel(x, 47);                                             // Set pixel, (x 0..83, y 0..47, on=true) → void
        lcd.setPixel(x, x >> 1);                                         // Set pixel, (x 0..83, y 0..47, on=true) → void
    }
    for (let y = 0; y < 48; y++) {
        lcd.setPixel(0, y);                                              // Set pixel, (x 0..83, y 0..47, on=true) → void
        lcd.setPixel(83, y);                                             // Set pixel, (x 0..83, y 0..47, on=true) → void
    }
    await lcd.show();                                                    // Send framebuffer to the display, () → Promise<void>
    connection.close();
    process.exit(0);
})().catch((e) => { console.error(e); process.exit(1); });
