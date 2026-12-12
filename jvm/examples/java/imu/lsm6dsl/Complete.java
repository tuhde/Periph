///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.imu.LSM6DSLFull;

public class Complete {

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x6A").replaceFirst("^0[xX]", ""), 16);

        try (var connection = new I2CConnection(bus, addr)) {
            var imu = new LSM6DSLFull(connection); // Create LSM6DSL driver, (connection) → void

            var a = imu.accel(); // Read 3-axis acceleration, () → double[] m/s²
            //                    sensitivity 0.061 mg/LSB × 2^fullScale
            var g = imu.gyro(); // Read 3-axis angular rate, () → double[] rad/s
            //                    sensitivity 4.375 mdps/LSB × 2^fullScale
            var rawA = imu.accelRaw(); // Read raw accel counts, () → int[]
            var rawG = imu.gyroRaw(); // Read raw gyro counts, () → int[]
            var sample = imu.readAll(); // Read one coherent sample, () → Sample (accel m/s², gyro rad/s, tempC °C)
            //                    one 14-byte burst from OUT_TEMP_L
            var t = imu.temperature(); // Read die temperature, () → double °C
            var ready = imu.dataReady(); // Read new-data flags, () → boolean[] (accel, gyro, temp)

            imu.configureAccel(1, 6, false); // Configure accelerometer, (fullScale, odr, lowPower) → void
            //                    ±4 g at 416 Hz, high-performance mode
            imu.configureGyro(2, 6, false); // Configure gyroscope, (fullScale, odr, lowPower) → void
            //                    ±500 dps at 416 Hz
            imu.configureAccelFilters(true, false, false, 0, false, false); // Configure accel filters, (lpf1OdrDiv4, analogBw400Hz, lpf2, cutoff, highPass, lowNoise) → void
            imu.configureGyroFilters(true, 1, false, 0); // Configure gyro filters, (lpf1, bandwidth, highPass, hpCutoff) → void
            imu.setGyroSleep(false); // Set gyro sleep mode, (enabled) → void

            imu.enableTimestamp(true, false); // Enable timestamp counter, (enabled, highResolution) → void
            //                    6.4 ms per LSB
            var ts = imu.timestamp(); // Read timestamp counter, () → int
            imu.resetTimestamp(); // Reset timestamp counter, () → void
            imu.setAccelOffset(0.0, 0.0, 0.0); // Set accel user offsets, (x, y, z m/s²) → void

            imu.configureFifo(6, 4, 1, 1, 60, false, false); // Configure FIFO, (mode, odr, gyroDecimation, accelDecimation, watermark, stopOnThreshold, temperature) → void
            //                    continuous mode, 104 Hz, watermark 60 words
            Thread.sleep(200);
            var fifoStatus = imu.fifoStatus(); // Read FIFO status flags, () → int
            var fifoWords = imu.fifoCount(); // Read unread FIFO words, () → int
            var pattern = imu.fifoPattern(); // Read FIFO pattern, () → int
            var data = imu.readFifo(-1); // Drain the FIFO, (words) → byte[]
            //                    little-endian 16-bit words, 6 per sample set
            imu.resetFifo(); // Empty the FIFO, () → void

            imu.configureWakeUp(0.5, 0, true); // Configure wake-up, (thresholdG, duration, slopeFilter) → void
            imu.configureFreeFall(312, 3); // Configure free fall, (thresholdMg, duration) → void
            imu.configureTap(1.0, 0x07, 1, 1, 3, true); // Configure tap, (thresholdG, axes, shock, quiet, duration, doubleTap) → void
            //                    needs an accelerometer ODR of 416 Hz or more
            var tap = imu.tapStatus(); // Read tap event, () → TapStatus (count, axes, negative)
            imu.configureOrientation(80, false); // Configure orientation, (thresholdDeg, fourD) → void
            var orient = imu.orientation(); // Read orientation source, () → int
            imu.configureInactivity(1, 2); // Configure inactivity, (mode, sleepDuration) → void
            imu.enableBasicInterrupts(true); // Enable basic interrupts, (enabled) → void

            imu.configurePedometer(16, false, 6, 6); // Configure pedometer, (threshold, use4g, debounceTime, debounceSteps) → void
            //                    bank A write; the sensors are paused for about 80 ms
            imu.enablePedometer(true); // Enable pedometer, (enabled) → void
            var steps = imu.stepCount(); // Read step count, () → int
            imu.resetStepCount(); // Reset step counter, () → void
            imu.enableTilt(true); // Enable tilt detection, (enabled) → void
            imu.configureSignificantMotion(6); // Configure significant motion, (threshold) → void
            imu.enableSignificantMotion(true); // Enable significant motion, (enabled) → void

            imu.configureInterruptPins(false, false, true, false, false); // Configure interrupt pads, (activeLow, openDrain, latched, pulsedDataReady, allOnInt1) → void
            imu.enableInterrupt(LSM6DSLFull.SOURCE_WAKE_UP, 1); // Route a source to a pin, (source, pin) → void
            var status = imu.pollInterrupt(); // Poll interrupt status, () → int
            imu.disableInterrupt(LSM6DSLFull.SOURCE_WAKE_UP, 1); // Remove a source from a pin, (source, pin) → void
            imu.onInterrupt(s -> System.out.printf("interrupt 0x%04X%n", s)); // Subscribe to interrupts, (callback) → void
            Thread.sleep(100);
            imu.offInterrupt(); // Unsubscribe from interrupts, () → void

            var accelTest = imu.selfTestAccel(); // Run accel self-test, () → SelfTestResult (passed, values m/s²)
            var gyroTest = imu.selfTestGyro(); // Run gyro self-test, () → SelfTestResult (passed, values rad/s)
            imu.reset(); // Soft reset, () → void

            System.out.printf("a=%.2f t=%.1f ts=%d fifo=%d words steps=%d status=0x%04X%n", a[0], t, ts, fifoWords, steps, status);
            System.out.printf("accel self-test %s, gyro self-test %s%n", (accelTest.passed ? "PASS" : "FAIL"), (gyroTest.passed ? "PASS" : "FAIL"));
            System.out.printf("Complete example done%n");
        }
    }
}
