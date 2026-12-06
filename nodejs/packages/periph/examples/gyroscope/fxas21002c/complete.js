const { I2CConnection } = require('../../src/connection/i2c_linux');
const { FXAS21002CFull } = require('../../src/chips/gyroscope/fxas21002c');

const conn = new I2CConnection(1, 0x20);
const gyro = new FXAS21002CFull(conn);

async function main() {
    await gyro.configure(200, 500, 0, false);  // Configure, (odr Hz, fullScale dps, bandwidth 0-2, doubleRange)
    // sets ODR=200 Hz, full scale=±500 dps, LPF widest, FS_DOUBLE off

    await gyro.setHighPass(true, 1);  // Set high-pass filter, (enable, cutoff 0-3)
    // enables the HPF with cutoff code 1

    await gyro.setFifo('circular', 16);  // Configure FIFO, (mode 'off'/'circular'/'stop', watermark 0-32)
    // circular buffer with a watermark flag at 16 samples

    await gyro.setRateThreshold(100.0, 'xyz', 5, true);  // Set rate threshold, (thresholdDps, axes, count, latch, clearOnBelow)
    // flags |rate| above 100 dps on any axis for 5 samples, latched

    await gyro.setInterruptPin(false, false);  // Set INT pin electrical mode, (activeHigh, openDrain)
    // INT pins active-low push-pull

    await gyro.enableInterrupt(FXAS21002CFull.SOURCE_RATE_THRESHOLD, 1);  // Enable interrupt source, (source, pin 1/2)
    // routes the rate-threshold event to INT1

    await gyro.setWrapToOne(false);  // Set auto-increment wrap, (enable)
    // register pointer wraps to STATUS after OUT_Z_LSB

    console.log('WHO_AM_I: 0x' + (await gyro.whoAmI()).toString(16).toUpperCase());  // Read WHO_AM_I, () -> int
    // returns 0xD7
    console.log('temperature:', await gyro.temperature(), 'degC');  // Read temperature, () -> int °C
    console.log('status: 0x' + (await gyro.readStatus()).toString(16));  // Read DR_STATUS, () -> int

    setInterval(async () => {
        if (await gyro.dataReady()) {  // Check data ready, () -> bool
            const [x, y, z] = await gyro.gyro();  // Read angular rate, () -> [float, float, float] rad/s
            const [dx, dy, dz] = await gyro.gyroDps();  // Read angular rate, () -> [float, float, float] deg/s
            const [rx, ry, rz] = await gyro.gyroRaw();  // Read raw counts, () -> [int, int, int]
            console.log(`rad/s=(${x.toFixed(3)},${y.toFixed(3)},${z.toFixed(3)}) dps=(${dx.toFixed(1)},${dy.toFixed(1)},${dz.toFixed(1)}) raw=(${rx},${ry},${rz})`);
            if ((await gyro.fifoCount()) >= 16) {  // Read FIFO sample count, () -> int
                const samples = await gyro.readFifo();  // Drain the FIFO, () -> Array<[float, float, float]> rad/s
                console.log('FIFO:', samples.length, 'samples');
            }
            const flags = await gyro.pollInterrupt();  // Read interrupt sources, () -> int
            if (flags & FXAS21002CFull.SOURCE_RATE_THRESHOLD) {
                console.log('rate threshold: 0x' + (await gyro.readRateThreshold()).toString(16));  // Read RT_SRC (clears latch), () -> int
            }
        }
    }, 20);
}

main().catch(console.error);
