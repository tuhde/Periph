'use strict';

const { I2CConnection } = require('../../../src/connection/i2c');
const { LSM6DSLFull } = require('../../../src/chips/imu/lsm6dsl');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x6A', 16);

const sleep = (ms) => new Promise(r => setTimeout(r, ms));

async function main() {
    const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
    const imu = new LSM6DSLFull(connection);                     // Create LSM6DSL driver, (connection) → void

    const [ax, ay, az] = await imu.accel();                      // Read 3-axis acceleration, () → [number, number, number] m/s²
                                                                 // converts raw counts at 0.061 mg/LSB (±2 g)
    const [gx, gy, gz] = await imu.gyro();                       // Read 3-axis angular rate, () → [number, number, number] rad/s
                                                                 // converts raw counts at 8.75 mdps/LSB (±250 dps)
    const [rax, ray, raz] = await imu.accelRaw();                // Read raw accel counts, () → [number, number, number]
                                                                 // one 6-byte burst, signed 16-bit
    const [rgx, rgy, rgz] = await imu.gyroRaw();                 // Read raw gyro counts, () → [number, number, number]
                                                                 // one 6-byte burst, signed 16-bit
    const [accel, gyro, temp] = await imu.readAll();             // Read one coherent sample, () → [[number, number, number], [number, number, number], number] m/s², rad/s, °C
                                                                 // one 14-byte burst of registers 0x20…0x2D
    const t = await imu.temperature();                           // Read die temperature, () → number °C
                                                                 // 25 + raw / 256
    const [xlReady, gReady, tReady] = await imu.dataReady();     // Check for new data, () → [boolean, boolean, boolean]
                                                                 // STATUS_REG XLDA / GDA / TDA

    await imu.configureAccel(1, 5, false);                       // Configure accelerometer, (fullScale=0, odr=4, lowPower=false) → void
                                                                 // 0=±2, 1=±4, 2=±8, 3=±16 g; odr code 5 = 208 Hz
    await imu.configureGyro(2, 5, false);                        // Configure gyroscope, (fullScale=1, odr=4, lowPower=false) → void
                                                                 // 0=±125, 1=±250, 2=±500, 3=±1000, 4=±2000 dps
    await imu.configureAccelFilters(false, false, true, 1, false, false); // Configure accel filters, (lpf1OdrDiv4=false, analogBw400Hz=false, lpf2=false, cutoff=0, highPass=false, lowNoise=false) → void
                                                                 // LPF2 with HPCF 1 = ODR/100
    await imu.configureGyroFilters(true, 1, false, 0);           // Configure gyro filters, (lpf1=false, bandwidth=0, highPass=false, hpCutoff=0) → void
                                                                 // LPF1 with FTYPE 1
    await imu.setGyroSleep(false);                               // Set gyro sleep, (enabled) → void
                                                                 // CTRL4_C.SLEEP

    await imu.enableTimestamp(true, false);                      // Enable timestamp, (enabled=true, highResolution=false) → void
                                                                 // 6.4 ms per LSB
    await sleep(200);
    const ts = await imu.timestamp();                            // Read timestamp, () → number
                                                                 // 24-bit counter
    await imu.resetTimestamp();                                  // Reset timestamp, () → void
                                                                 // writes 0xAA to TIMESTAMP2_REG
    await imu.setAccelOffset(0, 0, 0);                           // Set accel offsets, (x, y, z) m/s² → void
                                                                 // fine weight 2^-10 g per LSB

    await imu.configureFifo(6, 4, 1, 1, 60, false, false);       // Configure FIFO, (mode=6, odr=4, gyroDecimation=1, accelDecimation=1, watermark=0, stopOnThreshold=false, temperature=false) → void
                                                                 // continuous mode, 104 Hz, watermark 60 words
    await sleep(500);
    const fifoFlags = await imu.fifoStatus();                    // Read FIFO flags, () → number
                                                                 // raw FIFO_STATUS2 byte
    const fifoWords = await imu.fifoCount();                     // Read FIFO fill, () → number words
                                                                 // DIFF_FIFO[10:0]
    const pattern = await imu.fifoPattern();                     // Read FIFO pattern, () → number
                                                                 // index of the next word
    const data = await imu.readFifo();                           // Drain the FIFO, (words?) → Buffer
                                                                 // one word per transaction
    await imu.resetFifo();                                       // Reset the FIFO, () → void
                                                                 // bypass, then the configured mode
    await imu.configureFifo(0);                                  // Back to bypass, (mode=6, …) → void
                                                                 // FIFO off

    await imu.configureWakeUp(0.5, 0, true);                     // Configure wake-up, (thresholdG=0.5, duration=0, slopeFilter=true) → void
                                                                 // threshold resolution full scale / 64
    await imu.configureFreeFall(312, 3);                         // Configure free fall, (thresholdMg=312, duration=3) → void
                                                                 // nearest of 156…500 mg
    await imu.configureTap(1.0, 0b111, 2, 2, 3, true);           // Configure tap, (thresholdG=1.0, axes=0b111, shock=2, quiet=2, duration=3, doubleTap=true) → void
                                                                 // single and double tap on all axes
    const [taps, axes, negative] = await imu.tapStatus();        // Read tap event, () → [number, number, boolean]
                                                                 // TAP_SRC
    await imu.configureOrientation(80, false);                   // Configure orientation, (thresholdDeg=80, fourD=false) → void
                                                                 // 6D at 80 degrees
    const orient = await imu.orientation();                      // Read orientation, () → number
                                                                 // raw D6D_SRC
    await imu.configureInactivity(1, 1);                         // Configure inactivity, (mode=1, sleepDuration=1) → void
                                                                 // accelerometer to 12.5 Hz when inactive
    await imu.enableBasicInterrupts(true);                       // Enable basic interrupts, (enabled=true) → void
                                                                 // TAP_CFG.INTERRUPTS_ENABLE

    await imu.configurePedometer(16, false, 13, 6);              // Configure pedometer, (threshold=16, use4g=false, debounceTime=13, debounceSteps=6) → void
                                                                 // bank A, sensors powered down meanwhile
    await imu.enablePedometer(true);                             // Enable pedometer, (enabled=true) → void
                                                                 // CTRL10_C PEDO_EN + FUNC_EN
    const steps = await imu.stepCount();                         // Read step count, () → number
                                                                 // 16-bit counter
    await imu.resetStepCount();                                  // Reset step count, () → void
                                                                 // pulses PEDO_RST_STEP
    await imu.enableTilt(true);                                  // Enable tilt detection, (enabled=true) → void
                                                                 // CTRL10_C TILT_EN
    await imu.configureSignificantMotion(6);                     // Configure significant motion, (threshold=6) → void
                                                                 // bank A SM_THS
    await imu.enableSignificantMotion(true);                     // Enable significant motion, (enabled=true) → void
                                                                 // CTRL10_C SIGN_MOTION_EN
    await imu.enablePedometer(false);
    await imu.enableTilt(false);
    await imu.enableSignificantMotion(false);

    await imu.configureInterruptPins(false, false, false, false, false); // Configure interrupt pads, (activeLow=false, openDrain=false, latched=false, pulsedDataReady=false, allOnInt1=false) → void
                                                                 // active-high push-pull
    await imu.enableInterrupt(LSM6DSLFull.SOURCE_DATA_READY_XL, 1); // Route a source, (source, pin=1) → void
                                                                 // accelerometer data ready on INT1
    await imu.onInterrupt((status) => {});                       // Subscribe to interrupts, (callback) → void
                                                                 // callback receives the status number
    await sleep(100);
    await imu.offInterrupt();                                    // Unsubscribe, () → void
                                                                 // stops the handler
    const status = await imu.pollInterrupt();                    // Poll interrupt status, () → number
                                                                 // SOURCE_* bit layout
    await imu.disableInterrupt(LSM6DSLFull.SOURCE_DATA_READY_XL, 1); // Remove a source, (source, pin=1) → void
                                                                 // clears the routing bit

    const [accelOk, accelDelta] = await imu.selfTestAccel();     // Run accel self-test, () → [boolean, [number, number, number]] m/s²
                                                                 // keep the device still
    const [gyroOk, gyroDelta] = await imu.selfTestGyro();        // Run gyro self-test, () → [boolean, [number, number, number]] rad/s
                                                                 // keep the device still
    await imu.reset();                                           // Soft reset, () → void
                                                                 // run init again by creating a new driver
    console.log(ax, ay, az, gx, gy, gz, rax, ray, raz, rgx, rgy, rgz, accel, gyro, temp, t, xlReady, gReady, tReady,
        ts, fifoFlags, fifoWords, pattern, data.length, taps, axes, negative, orient, steps, status,
        accelDelta, gyroDelta);
    console.log('self-test accel %s gyro %s', accelOk, gyroOk);
    console.log('Complete example done');
}

main().catch(err => { console.error(err); process.exit(1); });
