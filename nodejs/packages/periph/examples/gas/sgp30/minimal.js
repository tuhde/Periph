'use strict';

const { I2CConnection } = require('../../../src/connection/i2c');
const { SGP30Minimal } = require('../../../src/chips/gas/sgp30');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x58', 16);
const sleep = (ms) => new Promise(r => setTimeout(r, ms));

const connection = new I2CConnection(I2C_BUS, I2C_ADDR);                 // Create I²C connection, (bus=1, addr=0x58) → Connection
const sensor = new SGP30Minimal(connection);                             // Create SGP30 driver, (connection) → void

async function main() {
    await sensor.init();                                                 // Read serial ID, Init_air_quality, () → void
    while (true) {
        const r = await sensor.read();                                   // Measure air quality, () → {co2eq_ppm ppm, tvoc_ppb ppb}
        console.log('CO2eq %d ppm  TVOC %d ppb', r.co2eq_ppm, r.tvoc_ppb);
        await sleep(1000);
    }
}

main().catch(err => { console.error(err); process.exit(1); });
