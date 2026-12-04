'use strict';

const { I2CConnection } = require('../../../src/connection/i2c');
const { IST8310Full } = require('../../../src/chips/magnetometer/ist8310');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x0E', 16);

const connection = new I2CConnection(I2C_BUS, I2C_ADDR);                 // Create I²C connection, (bus=1, addr=0x0E) → Connection
// Address 0x0C + CAD pins: 0x0C (both VSS) … 0x0F (both VDD); floating CAD pins give 0x0E.
const sensor = new IST8310Full(connection);                              // Create IST8310 driver, (connection, rstPin=null) → void

async function main() {
    await sensor.init();                                                 // Check WAI, set 16× averaging and normal pulse duration, () → void

    console.log((await sensor.whoAmI()).toString(16));                   // Device ID, () → number (0x10)
    console.log(await sensor.readField());                               // Measure magnetic field, () → {x µT, y µT, z µT}
    // Single measurement (CNTL1 ← 0x01), waits for DRDY (≤ 50 ms); rejects with IST8310Error on timeout.
    console.log(await sensor.readRaw());                                 // Raw counts, () → {x, y, z}
    // Signed 16-bit counts, 3.3 LSB/µT.
    console.log(await sensor.heading(2.5));                              // Compass heading, (declinationDeg=0) → number degrees 0–360
    // Sensor plane level: atan2(y, x) plus the declination.
    console.log(await sensor.dataReady());                               // DRDY flag, () → boolean
    console.log(await sensor.dataOverrun());                             // Data-overrun flag, () → boolean
    await sensor.setAveraging(4, 4);                                     // Averaging, (xzSamples, ySamples: 1/2/4/8/16) → void
    // More samples lower the noise at the cost of a longer measurement.
    sensor.setOffset(1.0, -2.0, 0.5);                                    // Hard-iron offset, (x, y, z µT) → void
    console.log(sensor.getOffset());                                     // Hard-iron offset, () → [x, y, z] µT
    sensor.setOffset(0, 0, 0);
    console.log(await sensor.calibrate(5));                              // Min/max calibration, (seconds=10) → [x, y, z] µT
    // Rotate the board while it runs; the offset is stored and subtracted by readField.
    await sensor.softReset();                                            // Software reset, () → void
    // CNTL2 SRST, waits 50 ms and re-applies the defaults (16× averaging).
    // await sensor.resetPin();                                          // Pulse RSTN, () → void
    // Needs an OutputPin on RSTN passed as rstPin to the constructor.
    await connection.close();
}

main().catch(err => { console.error(err); process.exit(1); });
