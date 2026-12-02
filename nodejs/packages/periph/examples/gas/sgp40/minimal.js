'use strict';

const { I2CConnection } = require('../../../src/connection/i2c');
const { SGP40Minimal } = require('../../../src/chips/gas/sgp40');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x59', 16);
const sleep = (ms) => new Promise(r => setTimeout(r, ms));

const connection = new I2CConnection(I2C_BUS, I2C_ADDR);                 // Create I²C connection, (bus=1, addr=0x59) → Connection
const sensor = new SGP40Minimal(connection);                             // Create SGP40 driver, (connection) → void

async function main() {
    await sensor.init();                                                 // Read serial number, () → void
    while (true) {
        const r = await sensor.read();                                   // Measure VOC signal, () → {voc_raw ticks, voc_index}
        console.log('raw %d  VOC index %d', r.voc_raw, r.voc_index);
        await sleep(1000);
    }
}

main().catch(err => { console.error(err); process.exit(1); });
