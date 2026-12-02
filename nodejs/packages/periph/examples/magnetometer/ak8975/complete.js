'use strict';

const { I2CConnection } = require('../../../src/connection/i2c');
const { AK8975Full } = require('../../../src/chips/magnetometer/ak8975');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x0C', 16);
const sleep = (ms) => new Promise(r => setTimeout(r, ms));

const connection = new I2CConnection(I2C_BUS, I2C_ADDR);                 // Create I²C connection, (bus=1, addr=0x0C) → Connection
// Address 0x0C + (CAD1 << 1 | CAD0); the CSB pin must be tied to VID for I²C.
const sensor = new AK8975Full(connection);                               // Create AK8975 driver, (connection) → void

async function main() {
    await sensor.init();                                                 // Check WIA, read the fuse-ROM sensitivity, () → void
    // The chip stays in power-down; every read starts a single measurement.

    console.log((await sensor.whoAmI()).toString(16));                   // Device ID, () → number (0x48)
    console.log((await sensor.info()).toString(16));                     // AKM device information, () → number
    console.log(sensor.readSensitivity());                               // Fuse-ROM sensitivity values, () → [asax, asay, asaz]
    console.log(await sensor.readField());                               // Measure magnetic field, () → {x, y, z} µT
    // Single measurement (CNTL = 0x01), waits for DRDY (≤ 9 ms); rejects on HOFL / DERR / timeout.
    console.log(await sensor.readRaw());                                 // Raw counts, () → {x, y, z}
    // Signed counts without the sensitivity adjustment.
    console.log(await sensor.readStatus());                              // Status flags, () → {drdy, hofl, derr}
    // Reading ST2 clears DRDY.
    console.log(await sensor.heading(2.5));                              // Compass heading, (declinationDeg = 0) → degrees 0–360
    // Board flat: atan2(y, x) plus the declination.
    console.log(await sensor.selfTest());                                // Self-test, () → {passed, x, y, z}
    // Internal magnetic source; passes for |X|, |Y| ≤ 100 and −1000 ≤ Z ≤ −300 counts.
    sensor.setOffset(1.0, -2.0, 0.5);                                    // Hard-iron offset, (x, y, z µT) → void
    console.log(sensor.getOffset());                                     // Hard-iron offset, () → [x, y, z] µT
    sensor.setOffset(0, 0, 0);
    console.log(await sensor.calibrate(5));                              // Min/max calibration, (seconds = 10) → [x, y, z] µT
    // Rotate the board while it runs; the offset is stored and subtracted by readField.
    console.log(await sensor.pollInterrupt());                           // DRDY flag, () → boolean
    await sensor.onInterrupt((x, y, z) => console.log('DRDY', x, y, z)); // Subscribe to DRDY, (callback(x, y, z)) → void
    // Rising edge on connection.intPin, otherwise polled every 5 ms.
    await sleep(1000);
    await sensor.offInterrupt();                                         // Unsubscribe, () → void
    await sensor.powerDown();                                            // Power-down mode, () → void
    // await sensor.disableI2c(true);                                    // Disable I²C until power cycle, (confirm) → void
    // Irreversible without a power cycle.
    await connection.close();
}

main().catch(err => { console.error(err); process.exit(1); });
