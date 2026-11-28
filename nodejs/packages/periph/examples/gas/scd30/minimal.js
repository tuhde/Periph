'use strict';

const { I2CConnection } = require('../../../src/connection/i2c');
const { SCD30Minimal } = require('../../../src/chips/gas/scd30');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x61', 16);

const connection = new I2CConnection(I2C_BUS, I2C_ADDR);                 // Create I²C connection, (bus=1, addr=0x61) → Connection
const sensor = new SCD30Minimal(connection);                             // Create SCD30 driver, (connection) → void

async function main() {
    await sensor.init();                                                 // Read firmware/interval, start measuring, () → void
    while (true) {
        const r = await sensor.read();                                   // Wait for the next sample, () → {co2_ppm ppm, temperature_c °C, humidity_rh %RH}
        console.log('CO2 %s ppm  %s C  %s %%RH', r.co2_ppm.toFixed(0), r.temperature_c.toFixed(2), r.humidity_rh.toFixed(1));
    }
}

main().catch(err => { console.error(err); process.exit(1); });
