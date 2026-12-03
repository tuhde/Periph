'use strict';

const { I2CConnection } = require('../../../src/connection/i2c');
const { SPS30Minimal } = require('../../../src/chips/gas/sps30');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x69', 16);

const connection = new I2CConnection(I2C_BUS, I2C_ADDR);                 // Create I²C connection, (bus=1, addr=0x69) → Connection
const sensor = new SPS30Minimal(connection);                             // Create SPS30 driver, (connection) → void

async function main() {
    await sensor.init();                                                 // Read article code, start measurement, () → void
    while (true) {
        const r = await sensor.read();                                   // Wait for next sample, () → {pm1_0, pm2_5, pm4_0, pm10} µg/m³
        console.log('PM1.0 %s  PM2.5 %s  PM4.0 %s  PM10 %s ug/m3',
            r.pm1_0.toFixed(1), r.pm2_5.toFixed(1), r.pm4_0.toFixed(1), r.pm10.toFixed(1));
    }
}

main().catch(err => { console.error(err); process.exit(1); });
