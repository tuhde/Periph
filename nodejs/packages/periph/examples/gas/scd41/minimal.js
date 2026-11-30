'use strict';

const { I2CConnection } = require('../../../src/connection/i2c');
const { SCD41Minimal } = require('../../../src/chips/gas/scd41');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x62', 16);

const connection = new I2CConnection(I2C_BUS, I2C_ADDR);                 // Create I²C connection, (bus=1, addr=0x62) → Connection
const sensor = new SCD41Minimal(connection);                             // Create SCD41 driver, (connection) → void

async function main() {
    await sensor.init();                                                 // Stop, read serial, start periodic, () → void
    while (true) {
        const r = await sensor.read();                                   // Wait for the next sample, () → {co2_ppm ppm, temperature_c °C, humidity_rh %RH}
        console.log('CO2 %s ppm  %s C  %s %%RH', r.co2_ppm.toFixed(0), r.temperature_c.toFixed(2), r.humidity_rh.toFixed(1));
    }
}

main().catch(err => { console.error(err); process.exit(1); });
