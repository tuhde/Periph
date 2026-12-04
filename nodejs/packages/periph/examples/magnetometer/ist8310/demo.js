'use strict';

const { I2CConnection } = require('../../../src/connection/i2c');
const { IST8310Full } = require('../../../src/chips/magnetometer/ist8310');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x0E', 16);
const sleep = (ms) => new Promise(r => setTimeout(r, ms));

const connection = new I2CConnection(I2C_BUS, I2C_ADDR);                 // Create I²C connection, (bus=1, addr=0x0E) → Connection
const sensor = new IST8310Full(connection);                              // Create IST8310 driver, (connection, rstPin=null) → void

async function main() {
    await sensor.init();                                                 // Check WAI, set 16× averaging and normal pulse duration, () → void

    // --- Identity ---
    console.log('WAI 0x' + (await sensor.whoAmI()).toString(16));        // Device ID, () → number (0x10)

    // --- Hard-iron calibration ---
    // Rotate the board slowly through all orientations for 10 s.
    console.log('rotate the board for 10 s ...');
    console.log('offset', await sensor.calibrate(10));                   // Min/max calibration, (seconds=10) → [x, y, z] µT
    console.log('stored offset', sensor.getOffset());                    // Hard-iron offset, () → [x, y, z] µT

    // --- Digital compass: 5 Hz for 20 s ---
    for (let i = 0; i < 100; i++) {
        const { x, y, z } = await sensor.readField();                    // Measure magnetic field, () → {x µT, y µT, z µT}
        const heading = await sensor.heading(0);                         // Compass heading, (declinationDeg=0) → number degrees
        if (i % 5 === 0) console.log('%s uT  heading %s deg', Math.hypot(x, y, z).toFixed(1), heading.toFixed(1));
        await sleep(200);
    }

    // --- Averaging and noise at rest ---
    // Keep the board still: the spread of 20 raw X readings shrinks with more averaging.
    for (const n of [1, 4, 16]) {
        await sensor.setAveraging(n, n);                                 // Averaging, (xzSamples, ySamples: 1/2/4/8/16) → void
        const xs = [];
        for (let i = 0; i < 20; i++) xs.push((await sensor.readRaw()).x);   // Raw counts, () → {x, y, z}
        console.log('%sx averaging: X spread %d counts', String(n).padStart(2), Math.max(...xs) - Math.min(...xs));
    }

    // --- Status flags ---
    console.log('data ready', await sensor.dataReady(), 'overrun', await sensor.dataOverrun());   // DRDY flag, () → boolean / DOR flag, () → boolean

    // --- Soft reset restores the defaults (16x averaging) ---
    await sensor.softReset();                                            // Software reset, () → void
    sensor.setOffset(0, 0, 0);                                           // Hard-iron offset, (x, y, z µT) → void
    console.log('after reset', await sensor.readField());
    // resetPin() pulses RSTN instead; it needs an OutputPin passed as rstPin.
    await connection.close();
}

main().catch(err => { console.error(err); process.exit(1); });
