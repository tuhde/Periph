'use strict';

const { I2CConnection } = require('periph/src/connection/i2c');
const { ITG3200Full } = require('periph/src/chips/gyroscope/itg3200');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, ITG3200Full.I2C_ADDRESS);
    const gyro = new ITG3200Full(connection);                     // Create ITG3200 Full driver, (connection)
    await gyro.init();                                            // Write the default configuration, () → void
                                                                  // ±2000 °/s, 256 Hz low-pass, 1 kHz, X-gyro PLL

    console.log('WHO_AM_I 0x' + (await gyro.whoAmI()).toString(16));   // Read WHO_AM_I, () → number
    console.log('rates', await gyro.readGyro());                  // Read angular rates, () → [x, y, z] °/s
    console.log('raw', await gyro.readRaw());                     // Read raw counts, () → [x, y, z]
    console.log('temperature', await gyro.readTemperature());     // Read temperature, () → number °C
    console.log('all', await gyro.readAll());                     // Read all, () → [°C, [x, y, z]]

    await gyro.setSampleRate(100);                                // Set sample rate, (hz) → void
    console.log('rate', gyro.getSampleRate());                    // Read sample rate, () → number Hz
    await gyro.setDlpf(42);                                       // Set low-pass bandwidth, (bandwidthHz) → void
                                                                  // 256/188/98/42/20/10/5 Hz, keeps the output rate
    await gyro.setClockSource(1);                                 // Set clock source, (source) → void
                                                                  // 0 internal, 1-3 PLL X/Y/Z, 4/5 external

    await gyro.setStandby(false, false, true);                    // Set axis standby, (x, y, z) → void
    await gyro.setStandby(false, false, false);
    await gyro.sleep();                                           // Enter sleep mode, () → void
    await gyro.wake();                                            // Leave sleep mode, () → void
    await sleep(50);

    console.log('offset', await gyro.calibrate(100));             // Calibrate, (samples) → [x, y, z] °/s
                                                                  // keep the sensor still
    gyro.setOffset(0, 0, 0);                                      // Set offset, (x, y, z) → void
    console.log('offset', gyro.getOffset());                      // Read offset, () → [x, y, z] °/s

    await gyro.configureInterrupt(false, false, true, true);      // Configure INT pin, (activeLow, openDrain, latch, anyReadClear) → void
    await gyro.enableInterrupt(ITG3200Full.SOURCE_DATA_READY);    // Enable source, (source) → void
    console.log('status', await gyro.pollInterrupt());            // Read INT_STATUS, () → number
    await gyro.disableInterrupt(ITG3200Full.SOURCE_DATA_READY);   // Disable source, (source) → void

    await gyro.onInterrupt((status) => console.log('data ready', status)); // Subscribe, (callback, intPin) → void
    await sleep(1000);
    await gyro.offInterrupt();                                    // Unsubscribe, () → void

    await gyro.reset();                                           // Reset, () → void
    await connection.close();
})();
