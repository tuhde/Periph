'use strict';

const { I2CConnection } = require('../../../src/connection/i2c');
const { LSM6DSLFull } = require('../../../src/chips/imu/lsm6dsl');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x6A', 16);

const sleep = (ms) => new Promise(r => setTimeout(r, ms));

async function main() {
    let connection = new I2CConnection(I2C_BUS, I2C_ADDR);
    let imu = new LSM6DSLFull(connection);                       // Create LSM6DSL driver, (connection) → void

    // --- Built-in self-tests ---
    // The self-tests need the board lying still; the driver is re-created
    // afterwards so the sensors return to their default configuration.
    const [accelOk] = await imu.selfTestAccel();                 // Run accel self-test, () → [boolean, [number, number, number]] m/s²
    console.log('accel self-test:', accelOk ? 'PASS' : 'FAIL');
    const [gyroOk] = await imu.selfTestGyro();                   // Run gyro self-test, () → [boolean, [number, number, number]] rad/s
    console.log('gyro self-test:', gyroOk ? 'PASS' : 'FAIL');
    imu = new LSM6DSLFull(connection);                           // Create LSM6DSL driver, (connection) → void

    // --- Configure ±4 g / ±500 dps at 416 Hz ---
    // 416 Hz suits tap detection; the gyroscope LPF1 keeps the noise
    // bandwidth down and the timestamp counts in 6.4 ms steps.
    await imu.configureAccel(1, 6);                              // Configure accelerometer, (fullScale=0, odr=4, lowPower=false) → void
    await imu.configureGyro(2, 6);                               // Configure gyroscope, (fullScale=1, odr=4, lowPower=false) → void
    await imu.configureGyroFilters(true, 1);                     // Configure gyro filters, (lpf1=false, bandwidth=0, highPass=false, hpCutoff=0) → void
    await imu.enableTimestamp(true);                             // Enable timestamp, (enabled=true, highResolution=false) → void

    // --- Motion events ---
    // Steps, single/double taps, free fall and orientation changes are all
    // read back through pollInterrupt(); the latched flags clear on read.
    await imu.configurePedometer();                              // Configure pedometer, (threshold=16, …) → void
    await imu.enablePedometer(true);                             // Enable pedometer, (enabled=true) → void
    await imu.configureTap(1.0);                                 // Configure tap, (thresholdG=1.0, axes=0b111, …) → void
    await imu.configureFreeFall();                               // Configure free fall, (thresholdMg=312, duration=3) → void
    await imu.configureOrientation();                            // Configure orientation, (thresholdDeg=80, fourD=false) → void
    await imu.configureInterruptPins(false, false, true);        // Configure interrupt pads, (activeLow=false, openDrain=false, latched=true, …) → void

    // --- Stream into the FIFO ---
    // Continuous mode with a watermark of 60 words is drained once per second;
    // with both sensors undecimated every sample is a 6-word set (gyro XYZ, accel XYZ).
    await imu.configureFifo(6, 4, 1, 1, 60);                     // Configure FIFO, (mode=6, odr=4, …) → void
    await sleep(200);

    const start = Date.now();
    let lastFifo = start;
    while (Date.now() - start < 60000) {
        const [xlReady, gReady] = await imu.dataReady();         // Check for new data, () → [boolean, boolean, boolean]
        if (xlReady && gReady) {
            const [[ax, ay, az], [gx, gy, gz], temp] = await imu.readAll();  // Read one coherent sample, () → [[number, number, number], [number, number, number], number] m/s², rad/s, °C
            const roll = Math.atan2(ay, az) * 180 / Math.PI;
            const pitch = Math.atan2(-ax, Math.sqrt(ay * ay + az * az)) * 180 / Math.PI;
            const mag = Math.sqrt(gx * gx + gy * gy + gz * gz);
            console.log('roll %s pitch %s |gyro| %s rad/s  %s C  steps %d', roll.toFixed(1), pitch.toFixed(1),
                mag.toFixed(3), temp.toFixed(1), await imu.stepCount());  // Read step count, () → number
        }

        // --- Report taps, free fall and orientation ---
        const status = await imu.pollInterrupt();                // Poll interrupt status, () → number
        if (status & (LSM6DSLFull.SOURCE_SINGLE_TAP | LSM6DSLFull.SOURCE_DOUBLE_TAP)) {
            const [, axes] = await imu.tapStatus();              // Read tap event, () → [number, number, boolean]
            console.log('TAP %s on axis mask %d', (status & LSM6DSLFull.SOURCE_DOUBLE_TAP) ? 'double' : 'single', axes);
        }
        if (status & LSM6DSLFull.SOURCE_FREE_FALL) console.log('FREE FALL');
        if (status & LSM6DSLFull.SOURCE_ORIENTATION) {
            console.log('orientation 0x%s', (await imu.orientation()).toString(16));  // Read orientation, () → number
        }

        // --- Drain the FIFO once per second ---
        if (Date.now() - lastFifo >= 1000) {
            lastFifo = Date.now();
            const pattern = await imu.fifoPattern();             // Read FIFO pattern, () → number
            const n = await imu.fifoCount();                     // Read FIFO fill, () → number words
            const data = await imu.readFifo();                   // Drain the FIFO, (words?) → Buffer
            console.log('FIFO: %d words (%d bytes), pattern %d, %d sets, t=%d', n, data.length, pattern,
                Math.floor(data.length / 12), await imu.timestamp());  // Read timestamp, () → number
        }
        await sleep(100);
    }
}

main().catch(err => { console.error(err); process.exit(1); });
