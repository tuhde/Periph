'use strict';

const { I2CConnection } = require('../../../src/connection/i2c');
const { IST8310Minimal } = require('../../../src/chips/magnetometer/ist8310');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x0E', 16);
const sleep = (ms) => new Promise(r => setTimeout(r, ms));

const connection = new I2CConnection(I2C_BUS, I2C_ADDR);                 // Create I²C connection, (bus=1, addr=0x0E) → Connection
const sensor = new IST8310Minimal(connection);                            // Create IST8310 driver, (connection) → void

async function main() {
    await sensor.init();                                                 // Check WAI, set 16× averaging, () → void
    while (true) {
        const { x, y, z } = await sensor.readField();                    // Measure magnetic field, () → {x µT, y µT, z µT}
        console.log('X=%s uT  Y=%s uT  Z=%s uT', x.toFixed(1), y.toFixed(1), z.toFixed(1));
        await sleep(200);
    }
}

main().catch(err => { console.error(err); process.exit(1); });
