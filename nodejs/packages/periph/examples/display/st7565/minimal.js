// ST7565 minimal example: 128 x 64 monochrome LCD (EA DOGM128 or similar) on a Raspberry Pi (Node.js).
// Wiring: SI=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS1B=GPIO8 (CE0), A0=GPIO25, RSTB=GPIO17.
// Minimal use: a border and a diagonal on the 128 x 64 panel.
'use strict';
const { Default } = require('opengpio');
const { DisplayConnection } = require('../../../src/connection/display');
const { GpioOutputPin } = require('../../../src/connection/output_pin');
const { ST7565Minimal } = require('../../../src/chips/display/st7565');

const dc = new GpioOutputPin(Default.output({ chip: 0, line: 25 }));     // Create A0 (D/C) pin, (chip, line=25) → OutputPin
const res = new GpioOutputPin(Default.output({ chip: 0, line: 17 }));    // Create RSTB pin, (chip, line=17) → OutputPin
const connection = new DisplayConnection({ busNumber: 0, deviceNumber: 0, dc, res, maxSpeedHz: 4000000 }); // Create display connection, (busNumber, deviceNumber, dc, res, maxSpeedHz)
const lcd = new ST7565Minimal(connection);                               // Create ST7565 driver, (connection, width=128, height=64, columnOffset=4, bias=9,
                                                                         // regulationRatio=6.5, contrast=22, booster=4, segReverse=false, comReverse=true)

(async () => {
    await lcd.ready();
    lcd.clear();                                                         // Clear framebuffer, () → void
    for (let x = 0; x < 128; x++) {
        lcd.setPixel(x, 0);                                              // Set pixel, (x 0..127, y 0..63, on=true) → void
        lcd.setPixel(x, 63);                                             // Set pixel, (x 0..127, y 0..63, on=true) → void
        lcd.setPixel(x, x >> 1);                                         // Set pixel, (x 0..127, y 0..63, on=true) → void
    }
    for (let y = 0; y < 64; y++) {
        lcd.setPixel(0, y);                                              // Set pixel, (x 0..127, y 0..63, on=true) → void
        lcd.setPixel(127, y);                                            // Set pixel, (x 0..127, y 0..63, on=true) → void
    }
    await lcd.show();                                                    // Send framebuffer to the display, () → Promise<void>
    connection.close();
    process.exit(0);
})().catch((e) => { console.error(e); process.exit(1); });
