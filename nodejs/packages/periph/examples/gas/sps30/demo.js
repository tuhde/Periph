'use strict';

const { I2CConnection } = require('../../../src/connection/i2c');
const { SPS30Full } = require('../../../src/chips/gas/sps30');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x69', 16);
const sleep = (ms) => new Promise(r => setTimeout(r, ms));

const connection = new I2CConnection(I2C_BUS, I2C_ADDR);                 // Create I²C connection, (bus=1, addr=0x69) → Connection
const sensor = new SPS30Full(connection);                                // Create SPS30 driver, (connection) → void

function band(pm25) {
    if (pm25 < 12) return 'good';
    if (pm25 < 35) return 'moderate';
    if (pm25 < 55) return 'unhealthy for sensitive groups';
    return 'unhealthy';
}

async function main() {
    // --- Identity and configuration ---
    // The article code doubles as the presence check; the cleaning interval is
    // stored in the module (default 7 days).
    await sensor.init();                                                 // Read article code, start measurement, () → void
    console.log('article code ', await sensor.articleCode());            // Article code, () → string
    console.log('serial number', await sensor.serialNumber());           // Serial number, () → string
    console.log('cleaning every %d s', await sensor.getCleaningInterval()); // Auto-cleaning interval, () → number s

    // --- Dust monitor: 30 s of samples ---
    // init() started the measurement; the fan needs < 8 s before the values are
    // valid. One sample per second, printed every 2 s.
    await sensor.start();                                                // Start measurement, () → void
    const t0 = Date.now();
    while (Date.now() - t0 < 30000) {
        const v = await sensor.readAll();                                // All ten values, () → object µg/m³, 1/cm³, µm
        console.log('PM1.0 %s  PM2.5 %s  PM4.0 %s  PM10 %s ug/m3  size %s um  -> %s',
            v.pm1_0.toFixed(1), v.pm2_5.toFixed(1), v.pm4_0.toFixed(1), v.pm10.toFixed(1),
            v.typical_size_um.toFixed(2), band(v.pm2_5));
        await sleep(1000);
        console.log('mass only:', await sensor.read());                  // Mass concentrations, () → {pm1_0 … pm10} µg/m³
    }

    // --- Particle counts ---
    // The number-concentration bins are cumulative: nc2_5 counts every particle
    // from 0.3 µm to 2.5 µm, so the values never decrease from left to right.
    const n = await sensor.readNumberConcentration();                    // Number concentrations, () → object 1/cm³
    console.log('per cm3: <0.5 %s  <1.0 %s  <2.5 %s  <4.0 %s  <10 %s', n.nc0_5.toFixed(1),
        n.nc1_0.toFixed(1), n.nc2_5.toFixed(1), n.nc4_0.toFixed(1), n.nc10.toFixed(1));

    // --- Manual fan cleaning ---
    // The fan runs at full speed for 10 s and the values are not updated; the
    // call resolves after that time, so no output is printed meanwhile.
    console.log('fan cleaning (10 s) ...');
    await sensor.startFanCleaning();                                     // Manual fan cleaning, () → void
    while (!(await sensor.dataReady())) await sleep(200);                // Data-ready flag, () → boolean
    console.log('after cleaning:', await sensor.read());                 // Mass concentrations, () → object µg/m³

    // --- Auto-cleaning interval ---
    // PERMANENT WRITE: the interval lives in non-volatile memory, so it is set
    // to 4 days and restored right away. A read returns the old value until the
    // next start or reset.
    const old = await sensor.getCleaningInterval();                      // Auto-cleaning interval, () → number s
    await sensor.setCleaningInterval(4 * 24 * 3600);                     // Set auto-cleaning interval, (seconds) → void
    await sensor.setCleaningInterval(old);                               // Set auto-cleaning interval, (seconds) → void
    console.log('cleaning interval restored to %d s', old);

    // --- Raw pointer access ---
    // readWord / writeCommand handle the CRCs; here the data-ready flag and a
    // Stop Measurement command.
    console.log('raw data-ready word:', (await sensor.readWord(0x0202)).toString('hex')); // Raw read, (pointer) → Buffer
    await sensor.writeCommand(0x0104);                                   // Raw write, (pointer, data=[]) → void

    // --- Idle mode and reset ---
    // Stopped, the module draws < 8 mA and the fan rests; the data-ready flag
    // stays clear. reset() returns to the power-on state (Idle mode).
    await sensor.stop();                                                 // Stop measurement, () → void
    await sleep(2000);
    console.log('data ready while idle:', await sensor.dataReady());     // Data-ready flag, () → boolean
    await sensor.reset();                                                // Software reset, () → void
    console.log('reset done, module idle');
    await connection.close();
}

main().catch(err => { console.error(err); process.exit(1); });
