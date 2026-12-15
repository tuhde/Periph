'use strict';
const { I2CConnection } = require('../../../src/connection/i2c');
const { PCF2119Minimal } = require('../../../src/chips/display/pcf2119');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1',  10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR  || '0x3A', 16);

const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
// vlcd = 5.0 V switches the internal LCD voltage generator on; use null with an external VLCD supply
// (a board without external supply shows nothing while vlcd is null).
const lcd = new PCF2119Minimal(connection, 2119, 'A', 5.0);  // Create PCF2119 driver, (connection, variant=2119, charset='A', vlcd=null) 2 x 16, display on, cursor off

(async () => {
    await lcd.printAt(0, 0, 'Hello, Periph!');               // Write text, (col, row, text) → void
    await lcd.printAt(0, 1, 'PCF2119 2 x 16');               // Write text, (col, row, text) → void

    await connection.close();
    console.log('===DONE: 0 passed, 0 failed===');
})();
