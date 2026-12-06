const { I2CConnection } = require('../../src/connection/i2c_linux');
const { FXAS21002CFull } = require('../../src/chips/gyroscope/fxas21002c');

const conn = new I2CConnection(1, 0x20);
const gyro = new FXAS21002CFull(conn);
const sleep = ms => new Promise(r => setTimeout(r, ms));

async function main() {
    // --- Configure for a yaw integrator at 200 Hz, ±500 dps ---
    // 200 Hz gives a 5 ms integration step; ±500 dps leaves headroom for brisk
    // hand rotation; LPF code 0 keeps the widest bandwidth.
    await gyro.configure(200, 500, 0);  // Configure, (odr Hz, fullScale dps, bandwidth 0-2, doubleRange)

    // --- Calibrate the zero-rate offset (keep the device still) ---
    // Averaging 200 samples (1 s) gives the per-axis bias to subtract later.
    console.log('Calibrating, keep the device stationary...');
    let sx = 0, sy = 0, sz = 0;
    for (let i = 0; i < 200; i++) {
        while (!(await gyro.dataReady())) await sleep(1);  // Check data ready, () -> bool
        const [x, y, z] = await gyro.gyro();  // Read angular rate, () -> [float, float, float] rad/s
        sx += x; sy += y; sz += z;
    }
    const offZ = sz / 200;
    console.log(`offsets: x=${(sx / 200).toFixed(5)} y=${(sy / 200).toFixed(5)} z=${offZ.toFixed(5)} rad/s`);

    // --- Integrate yaw for 10 s, flag shakes ---
    // Accumulate the offset-corrected z rate over the measured step time and
    // print the angle once per second. A vector magnitude above 3 rad/s prints SHAKE.
    let yaw = 0;
    let last = Date.now();
    let nextPrint = last + 1000;
    const end = last + 10000;
    while (last < end) {
        if (await gyro.dataReady()) {
            const [x, y, z] = await gyro.gyro();
            const now = Date.now();
            yaw += (z - offZ) * (now - last) / 1000;
            last = now;
            if (Math.sqrt(x * x + y * y + z * z) > 3.0) console.log('SHAKE');
            if (now >= nextPrint) {
                console.log(`yaw = ${yaw.toFixed(3)} rad`);
                nextPrint += 1000;
            }
        } else {
            await sleep(1);
        }
    }

    // --- Rate-threshold events ---
    // Trigger at 100 dps on all axes with a 5-sample debounce and report the
    // events through pollInterrupt for 5 s.
    await gyro.setRateThreshold(100.0, 'xyz', 5, true);  // Set rate threshold, (thresholdDps, axes, count, latch, clearOnBelow)
    await gyro.enableInterrupt(FXAS21002CFull.SOURCE_RATE_THRESHOLD, 1);  // Enable interrupt source, (source, pin 1/2)
    const until = Date.now() + 5000;
    while (Date.now() < until) {
        if ((await gyro.pollInterrupt()) & FXAS21002CFull.SOURCE_RATE_THRESHOLD) {  // Read interrupt sources, () -> int
            console.log('rate threshold event: RT_SRC=0x' + (await gyro.readRateThreshold()).toString(16));  // Read RT_SRC (clears latch), () -> int
        }
        await sleep(50);
    }
    await gyro.disableInterrupt(FXAS21002CFull.SOURCE_RATE_THRESHOLD);  // Disable interrupt source, (source)

    // --- Temperature and self-test ---
    // The temperature sensor is 1 degC/LSB; the self-test needs a stationary device.
    console.log('temperature:', await gyro.temperature(), 'degC');  // Read temperature, () -> int °C
    const [dx, dy, dz] = await gyro.selfTest();  // Run self-test, () -> [int, int, int] count deltas
    console.log(`self-test deltas: x=${dx} y=${dy} z=${dz}`);

    // --- Drain the FIFO in circular mode ---
    // Let the FIFO fill for 100 ms, then read everything it holds.
    await gyro.setFifo('circular', 0);  // Configure FIFO, (mode, watermark 0-32)
    await sleep(100);
    console.log('FIFO holds', await gyro.fifoCount(), 'samples');  // Read FIFO sample count, () -> int
    console.log('drained', (await gyro.readFifo()).length, 'samples');  // Drain the FIFO, () -> Array<[float, float, float]> rad/s
    await gyro.setFifo('off');
    process.exit(0);
}

main().catch(console.error);
