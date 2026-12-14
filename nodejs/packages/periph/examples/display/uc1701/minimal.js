// UC1701 minimal example: 102 x 64 monochrome LCD (EA DOGS102) on a Raspberry Pi (Node.js).
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCK=GPIO11, CS0=GPIO8 (CE0), CD=GPIO25, RST=GPIO17.
// Minimal use: a border and a diagonal on the 102 x 64 panel.
'use strict';
const { Default } = require('opengpio');
const { DisplayConnection } = require('../../../src/connection/display');
const { GpioOutputPin } = require('../../../src/connection/output_pin');
const { UC1701Minimal } = require('../../../src/chips/display/uc1701');

const dc = new GpioOutputPin(Default.output({ chip: 0, line: 25 }));     // Create CD (A0) pin, (chip, line=25) → OutputPin
const res = new GpioOutputPin(Default.output({ chip: 0, line: 17 }));    // Create RST pin, (chip, line=17) → OutputPin
const connection = new DisplayConnection({ busNumber: 0, deviceNumber: 0, dc, res, maxSpeedHz: 4000000 }); // Create display connection, (busNumber, deviceNumber, dc, res, maxSpeedHz)
const lcd = new UC1701Minimal(connection);                               // Create UC1701 driver, (connection, width=102, height=64, columnOffset=30, bias=9,
                                                                         // resistorRatio=7, contrast=16, segReverse=true, comReverse=false)

(async () => {
    await lcd.ready();
    lcd.clear();                                                         // Clear framebuffer, () → void
    for (let x = 0; x < 102; x++) {
        lcd.setPixel(x, 0);                                              // Set pixel, (x 0..101, y 0..63, on=true) → void
        lcd.setPixel(x, 63);                                             // Set pixel, (x 0..101, y 0..63, on=true) → void
        lcd.setPixel(x, x >> 1);                                         // Set pixel, (x 0..101, y 0..63, on=true) → void
    }
    for (let y = 0; y < 64; y++) {
        lcd.setPixel(0, y);                                              // Set pixel, (x 0..101, y 0..63, on=true) → void
        lcd.setPixel(101, y);                                            // Set pixel, (x 0..101, y 0..63, on=true) → void
    }
    await lcd.show();                                                    // Send framebuffer to the display, () → Promise<void>
    connection.close();
    process.exit(0);
})().catch((e) => { console.error(e); process.exit(1); });
