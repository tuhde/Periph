// SSD1327 minimal example: 1.5" 128 x 128 16-gray OLED module (SSD1327) over I2C on a Raspberry Pi (Node.js).
// Wiring: SDA=GPIO2, SCL=GPIO3 (/dev/i2c-1), VCC = 3V3, panel supply VCC (8-18 V) on the module; address 0x3C (SA0 = VSS) or 0x3D (SA0 = VCI). For 4-wire SPI use SSD1327SpiFull with a DisplayConnection (no BUSY). Minimal use: a gray ramp, a border and a diagonal.
'use strict';
const { I2CConnection } = require('../../../src/connection/i2c');
const { SSD1327Minimal } = require('../../../src/chips/display/ssd1327');

const connection = new I2CConnection(1, 0x3C);                        // Create I2C connection, (busNumber=1, addr=0x3C)
const lcd = new SSD1327Minimal(connection);                           // Create SSD1327 driver, (connection, width=128, height=128, remap=0x00)

(async () => {
    await lcd.ready();
    lcd.clear();                                                      // Clear framebuffer, (gray 0..15 = 0)
    for (let x = 0; x < 128; x++) {
        for (let y = 8; y < 24; y++) lcd.setPixel(x, y, x >> 3);      // Set pixel, (x 0..127, y 0..127, gray 0..15 = 15)
        lcd.setPixel(x, 0);                                           // Set pixel, (x 0..127, y 0..127, gray 0..15 = 15)
        lcd.setPixel(x, 127);                                         // Set pixel, (x 0..127, y 0..127, gray 0..15 = 15)
        lcd.setPixel(x, x, 10);                                       // Set pixel, (x 0..127, y 0..127, gray 0..15 = 15)
    }
    for (let y = 0; y < 128; y++) {
        lcd.setPixel(0, y);                                           // Set pixel, (x 0..127, y 0..127, gray 0..15 = 15)
        lcd.setPixel(127, y);                                         // Set pixel, (x 0..127, y 0..127, gray 0..15 = 15)
    }
    await lcd.show();                                                 // Send framebuffer to the display, ()
})().catch((e) => { console.error(e); process.exit(1); });
