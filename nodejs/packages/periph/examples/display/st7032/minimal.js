'use strict';
// Blank or solid display? Check contrast (setContrast) and the booster capacitors first; the ST7032 has no V0 trimmer.
const { I2CConnection } = require('../../../src/connection/i2c');
const { I2CCharLcdConnection } = require('../../../src/connection/charlcd_i2c');
const { ST7032Minimal } = require('../../../src/chips/display/st7032');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1',  10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x3E', 16);

const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
const link = new I2CCharLcdConnection(connection);           // Create I2C character LCD link, (connection)
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
const lcd = new ST7032Minimal(link);                        // Create ST7032 driver, (connection)

(async () => {
    await lcd.printAt(0, 0, 'Hello, world!');                // Write text, (col, row, text) → void
    for (let seconds = 0; seconds < 10; seconds++) {
        await lcd.printAt(0, 1, `Uptime ${seconds} s`);      // Write text, (col, row, text) → void
        await sleep(1000);
    }

    await connection.close();
    console.log('===DONE: 0 passed, 0 failed===');
})();
