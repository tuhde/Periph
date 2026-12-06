'use strict';

const { I2CConnection } = require('../../../src/connection/i2c');
const { EERAM47XXXMinimal } = require('../../../src/chips/memory/_47xxx');

const connection = new I2CConnection(1, 0x50, null, null, 2);                    // Create I2C connection, (bus=1, addr=0x50, intPin=null, enPin=null, regBytes=2) → Connection
const ram = new EERAM47XXXMinimal(connection);                                   // Create 47XXX driver, (connection, size=512) → void

let counter = 0;
setInterval(async () => {
    await ram.writeByte(0x0000, counter);                                        // Write a single byte, (address 0–size-1, value 0–255) → void
    const value = await ram.readByte(0x0000);                                    // Read a single byte, (address 0–size-1) → number
    console.log('Stored:', value);
    counter = (counter + 1) & 0xFF;
}, 1000);
