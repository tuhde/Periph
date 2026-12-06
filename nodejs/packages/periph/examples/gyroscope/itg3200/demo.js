'use strict';

const { I2CConnection } = require('periph/src/connection/i2c');
const { ITG3200Full } = require('periph/src/chips/gyroscope/itg3200');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, ITG3200Full.I2C_ADDRESS);
    const gyro = new ITG3200Full(connection);                     // Create ITG3200 Full driver, (connection)
    await gyro.init();                                            // Write the default configuration, () → void

    console.log('WHO_AM_I 0x' + (await gyro.whoAmI()).toString(16)); // Read WHO_AM_I, () → number
    console.log('Keep the board still: calibrating...');
    await sleep(500);
    console.log('offset', await gyro.calibrate(100));             // Calibrate, (samples) → [x, y, z] °/s

    await gyro.setSampleRate(100);                                // Set sample rate, (hz) → void
    console.log('Rotate the board about Z for 10 s');
    let heading = 0;
    for (let i = 0; i < 1000; i++) {
        heading += (await gyro.readGyro())[2] * 0.01;             // Read angular rates, () → [x, y, z] °/s
        await sleep(10);
    }
    console.log(`heading change ${heading.toFixed(1)} °`);

    for (const bandwidth of [256, 42, 5]) {
        await gyro.setDlpf(bandwidth);                            // Set low-pass bandwidth, (bandwidthHz) → void
        await sleep(50);
        const s = [];
        for (let i = 0; i < 100; i++) { s.push((await gyro.readGyro())[2]); await sleep(10); }
        const mean = s.reduce((a, b) => a + b, 0) / s.length;
        const sigma = Math.sqrt(s.reduce((a, b) => a + (b - mean) ** 2, 0) / s.length);
        console.log(`${bandwidth} Hz low-pass: noise ${sigma.toFixed(3)} °/s`);
    }

    console.log('temperature', await gyro.readTemperature());     // Read temperature, () → number °C

    let events = 0;
    await gyro.onInterrupt(() => { events++; });                  // Subscribe, (callback, intPin) → void
    await sleep(1000);
    await gyro.offInterrupt();                                    // Unsubscribe, () → void
    console.log('data-ready events in 1 s:', events);

    await gyro.sleep();                                           // Enter sleep mode, () → void
    await sleep(500);
    await gyro.wake();                                            // Leave sleep mode, () → void
    await gyro.setStandby(true, false, false);                    // Set axis standby, (x, y, z) → void
    await sleep(500);
    await gyro.setStandby(false, false, false);
    console.log('raw', await gyro.readRaw());                     // Read raw counts, () → [x, y, z]
    await gyro.reset();                                           // Reset, () → void
    await connection.close();
})();
