'use strict';

const { I2CConnection } = require('../../../src/connection/i2c');
const { MAG3110Full } = require('../../../src/chips/magnetometer/mag3110');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x0E', 16);
const sleep = (ms) => new Promise(r => setTimeout(r, ms));

const connection = new I2CConnection(I2C_BUS, I2C_ADDR);                 // Create I²C connection, (bus=1, addr=0x0E) → Connection
const sensor = new MAG3110Full(connection);                              // Create MAG3110 driver, (connection) → void

async function main() {
    await sensor.init();                                                 // Check WHO_AM_I, start 80 Hz / OSR 16 with automatic sensor resets, () → void

    // --- Identity and die temperature ---
    const id = await sensor.whoAmI();                                    // Device ID, () → number (0xC4)
    const temp = await sensor.readTemperature();                         // Die temperature, () → number °C
    console.log(`WHO_AM_I 0x${id.toString(16)}  die temperature ${temp} C`);

    // --- Hard-iron calibration ---
    // Rotate the board slowly through all orientations: 800 samples at 80 Hz take 10 s.
    console.log('rotate the board for 10 s ...');
    const off = await sensor.calibrateOffsets(800);                      // Hard-iron calibration, (samples=100) → {x, y, z counts}
    console.log('stored offsets', off, 'counts');

    // --- Compass: every 200 ms for 20 s ---
    // The Earth's field is 25–65 µT depending on the location.
    for (let i = 0; i < 100; i++) {
        const { x, y, z } = await sensor.readField();                    // Read magnetic field, () → {x µT, y µT, z µT}
        const heading = await sensor.heading();                          // Compass heading, () → number degrees 0–360
        console.log(`${Math.hypot(x, y, z).toFixed(1)} uT  heading ${heading.toFixed(1)} deg`);
        await sleep(200);
    }

    // --- Triggered measurement from STANDBY ---
    // The chip measures once and drops back to STANDBY (only the digital blocks stay powered).
    await sensor.standby();                                              // STANDBY, () → void
    console.log('triggered', await sensor.trigger());                    // Triggered measurement, () → {x µT, y µT, z µT}
    await sensor.active();                                               // ACTIVE, () → void

    // --- Magnetic sensor reset ---
    // Restores operation after a field above ±1000 µT (e.g. a magnet held close).
    await sensor.sensorReset();                                          // Magnetic sensor reset, () → void
    console.log('after reset', await sensor.readField());
    await connection.close();
}

main().catch(err => { console.error(err); process.exit(1); });
