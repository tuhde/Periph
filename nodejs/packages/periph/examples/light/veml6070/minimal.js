'use strict';

const { I2CConnection } = require('../../../src/connection/i2c');
const { VEML6070Minimal } = require('../../../src/chips/light/veml6070');

const I2C_BUS = parseInt(process.env.I2C_BUS || '1', 10);
const sleep = (ms) => new Promise(r => setTimeout(r, ms));

const connection = new I2CConnection(I2C_BUS, 0x38);                     // Create I²C connection, (bus=1, addr=0x38) → Connection
const connectionMsb = new I2CConnection(I2C_BUS, 0x39);                  // Create I²C connection, (bus=1, addr=0x39) → Connection
const sensor = new VEML6070Minimal(connection, connectionMsb);           // Create VEML6070 driver, (connection, connectionMsb) → void

async function main() {
    await sensor.init();                                                 // Start at 1T, ACK off, () → void
    while (true) {
        await sleep(200);                                                // at least one refresh time (125 ms at RSET 300 kΩ)
        console.log('%d steps', await sensor.readUva());                // Read UVA, () → number steps
    }
}

main().catch(err => { console.error(err); process.exit(1); });
