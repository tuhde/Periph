// SH1107 minimal example: 1.5" 128 x 128 OLED module (SH1107) over I2C on a Raspberry Pi (Node.js).
// Wiring: SDA=GPIO2, SCL=GPIO3 (/dev/i2c-1), VCC = 3V3; address 0x3C (SA0 = VSS) or 0x3D (SA0 = VDD1). Minimal use: a border and a diagonal on the 128 x 128 panel.
'use strict';
const { I2CConnection } = require('../../../src/connection/i2c');
const { SH1107Minimal } = require('../../../src/chips/display/sh1107');

const connection = new I2CConnection(1, 0x3C);                        // Create I2C connection, (busNumber=1, addr=0x3C)
const lcd = new SH1107Minimal(connection);                            // Create SH1107 driver, (connection, width=128, height=128, internalDcdc=true)

(async () => {
    await lcd.ready();
    lcd.clear();                                                      // Clear framebuffer, ()
    for (let x = 0; x < 128; x++) {
        lcd.setPixel(x, 0);                                           // Set pixel, (x 0..127, y 0..127, on=true)
        lcd.setPixel(x, 127);                                         // Set pixel, (x 0..127, y 0..127, on=true)
        lcd.setPixel(x, Math.floor(x / 2));                           // Set pixel, (x 0..127, y 0..127, on=true)
    }
    for (let y = 0; y < 128; y++) {
        lcd.setPixel(0, y);                                           // Set pixel, (x 0..127, y 0..127, on=true)
        lcd.setPixel(127, y);                                         // Set pixel, (x 0..127, y 0..127, on=true)
    }
    await lcd.show();                                                 // Send framebuffer to the display, () → Promise<void>
    connection.close();
    process.exit(0);
})().catch((e) => { console.error(e); process.exit(1); });
