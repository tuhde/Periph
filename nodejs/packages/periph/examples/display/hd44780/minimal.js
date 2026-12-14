'use strict';
// Blank display or solid blocks only? Turn the module's contrast trimmer (V0) first.
const { I2CConnection } = require('../../../src/connection/i2c');
const { PCF8574CharLcdConnection } = require('../../../src/connection/charlcd_pcf8574');
const { HD44780Minimal } = require('../../../src/chips/display/hd44780');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1',  10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x27', 16);

const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
const link = new PCF8574CharLcdConnection(connection);       // Create backpack link, (connection, pins={rs:0, rw:1, e:2, backlight:3, d4..d7:4..7})
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
const lcd = new HD44780Minimal(link);                        // Create HD44780 driver, (connection, columns=16, rows=2, rom='A00')

(async () => {
    await lcd.printAt(0, 0, 'Hello, world!');                // Write text, (col, row, text) → void
    for (let seconds = 0; seconds < 10; seconds++) {
        await lcd.printAt(0, 1, `Uptime ${seconds} s`);      // Write text, (col, row, text) → void
        await sleep(1000);
    }

    await connection.close();
    console.log('===DONE: 0 passed, 0 failed===');
})();
