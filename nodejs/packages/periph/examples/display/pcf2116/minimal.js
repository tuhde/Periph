'use strict';
const { I2CConnection } = require('../../../src/connection/i2c');
const { PCF2116Minimal } = require('../../../src/chips/display/pcf2116');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1',  10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR  || '0x3A', 16);

const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
const lcd = new PCF2116Minimal(connection);                  // Create PCF2116 driver, (connection) 2 x 24, display on, cursor off

(async () => {
    await lcd.printAt(0, 0, 'Hello, Periph!');               // Write text, (col, row, text) → void
    await lcd.printAt(0, 1, 'PCF2116 2 x 24');               // Write text, (col, row, text) → void

    await connection.close();
    console.log('===DONE: 0 passed, 0 failed===');
})();
