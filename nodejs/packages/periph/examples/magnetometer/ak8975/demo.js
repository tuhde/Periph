'use strict';

const { I2CConnection } = require('../../../src/connection/i2c');
const { AK8975Full } = require('../../../src/chips/magnetometer/ak8975');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x0C', 16);
const sleep = (ms) => new Promise(r => setTimeout(r, ms));

const connection = new I2CConnection(I2C_BUS, I2C_ADDR);                 // Create I²C connection, (bus=1, addr=0x0C) → Connection
const sensor = new AK8975Full(connection);                               // Create AK8975 driver, (connection) → void

async function main() {
    await sensor.init();                                                 // Check WIA, read the fuse-ROM sensitivity, () → void

    // --- Identity ---
    const id = await sensor.whoAmI();                                    // Device ID, () → number
    const info = await sensor.info();                                    // AKM device information, () → number
    console.log('WIA 0x%s  INFO 0x%s  ASA %s', id.toString(16), info.toString(16), sensor.readSensitivity());   // Fuse-ROM values, () → [asax, asay, asaz]

    // --- Self-test ---
    // The internal magnetic source must give |X|, |Y| <= 100 and -1000 <= Z <= -300 counts.
    const st = await sensor.selfTest();                                  // Self-test, () → {passed, x, y, z}
    console.log('self-test', st.passed ? 'PASSED' : 'FAILED', st.x, st.y, st.z);

    // --- Hard-iron calibration ---
    // Rotate the board slowly in all directions for 10 s.
    console.log('rotate the board for 10 s ...');
    console.log('offset', await sensor.calibrate(10));                   // Min/max calibration, (seconds = 10) → [x, y, z] µT

    // --- Digital compass: 5 Hz for 20 s ---
    for (let i = 0; i < 100; i++) {
        const { x, y, z } = await sensor.readField();                    // Measure magnetic field, () → {x, y, z} µT
        const heading = await sensor.heading(0);                         // Compass heading, (declinationDeg = 0) → degrees
        if (i % 5 === 0) console.log('%s uT  heading %s deg', Math.hypot(x, y, z).toFixed(1), heading.toFixed(1));
        await sleep(200);
    }

    // --- Status flags: DRDY clears when ST2 is read ---
    await sensor.readField();
    console.log('flags', await sensor.readStatus());                     // Status flags, () → {drdy, hofl, derr}
    console.log('after reading ST2', await sensor.readStatus());

    // --- DRDY interrupt (pin if wired, else polled every 5 ms) ---
    console.log('pollInterrupt', await sensor.pollInterrupt());          // DRDY flag, () → boolean
    await sensor.onInterrupt((x, y, z) => console.log('DRDY  %s %s %s uT', x.toFixed(1), y.toFixed(1), z.toFixed(1)));   // Subscribe to DRDY, (callback(x, y, z)) → void
    await sleep(1000);
    await sensor.offInterrupt();                                         // Unsubscribe, () → void
    sensor.setOffset(0, 0, 0);                                           // Hard-iron offset, (x, y, z µT) → void
    console.log('offset', sensor.getOffset());                           // Hard-iron offset, () → [x, y, z] µT
    await sensor.powerDown();                                            // Power-down mode, () → void
    await connection.close();
}

main().catch(err => { console.error(err); process.exit(1); });
