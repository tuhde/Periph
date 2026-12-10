///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.imu.LSM6DSLFull;

public class Demo {

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x6A").replaceFirst("^0[xX]", ""), 16);

        try (var connection = new I2CConnection(bus, addr)) {
            var imu = new LSM6DSLFull(connection); // Create LSM6DSL driver, (connection) → void

            // --- Built-in self-tests ---
            // The self-tests need the board lying still; the chip is reset afterwards so
            // the sensors return to their default configuration.
            var accelTest = imu.selfTestAccel(); // Run accel self-test, () → SelfTestResult (passed, values m/s²)
            System.out.printf("accel self-test: %s%n", (accelTest.passed ? "PASS" : "FAIL"));
            var gyroTest = imu.selfTestGyro(); // Run gyro self-test, () → SelfTestResult (passed, values rad/s)
            System.out.printf("gyro self-test: %s%n", (gyroTest.passed ? "PASS" : "FAIL"));
            imu.reset(); // Soft reset, () → void

            // --- Configure ±4 g / ±500 dps at 416 Hz ---
            // 416 Hz suits tap detection; the gyroscope LPF1 keeps the noise
            // bandwidth down and the timestamp counts in 6.4 ms steps.
            imu.configureAccel(1, 6, false); // Configure accelerometer, (fullScale, odr, lowPower) → void
            imu.configureGyro(2, 6, false); // Configure gyroscope, (fullScale, odr, lowPower) → void
            imu.configureGyroFilters(true, 1, false, 0); // Configure gyro filters, (lpf1, bandwidth, highPass, hpCutoff) → void
            imu.enableTimestamp(true, false); // Enable timestamp counter, (enabled, highResolution) → void

            // --- Motion events ---
            // Steps, single/double taps, free fall and orientation changes are all
            // read back through pollInterrupt(); the latched flags clear on read.
            imu.configurePedometer(16, false, 6, 6); // Configure pedometer, (threshold, use4g, debounceTime, debounceSteps) → void
            imu.enablePedometer(true); // Enable pedometer, (enabled) → void
            imu.configureTap(1.0, 0x07, 1, 1, 3, true); // Configure tap, (thresholdG, axes, shock, quiet, duration, doubleTap) → void
            imu.configureFreeFall(312, 3); // Configure free fall, (thresholdMg, duration) → void
            imu.configureOrientation(80, false); // Configure orientation, (thresholdDeg, fourD) → void
            imu.configureInterruptPins(false, false, true, false, false); // Configure interrupt pads, (activeLow, openDrain, latched, pulsedDataReady, allOnInt1) → void

            // --- Stream into the FIFO ---
            // Continuous mode with a watermark of 60 words is drained once per second;
            // with both sensors undecimated every sample is a 6-word set (gyro XYZ, accel XYZ).
            imu.configureFifo(6, 4, 1, 1, 60, false, false); // Configure FIFO, (mode, odr, gyroDecimation, accelDecimation, watermark, stopOnThreshold, temperature) → void
            Thread.sleep(200);

            var lastFifo = System.currentTimeMillis();
            for (int i = 0; i < 600; i++) {
                var ready = imu.dataReady(); // Check for new data, () → boolean[] (accel, gyro, temp)
                if (ready[0] && ready[1]) {
                    var s = imu.readAll(); // Read one coherent sample, () → Sample (accel m/s², gyro rad/s, tempC °C)
                    var roll = Math.toDegrees(Math.atan2(s.accel[1], s.accel[2]));
                    var pitch = Math.toDegrees(Math.atan2(-s.accel[0], Math.hypot(s.accel[1], s.accel[2])));
                    var mag = Math.sqrt(s.gyro[0] * s.gyro[0] + s.gyro[1] * s.gyro[1] + s.gyro[2] * s.gyro[2]);
                    System.out.printf("roll %6.1f pitch %6.1f |gyro| %.3f rad/s  %.1f C  steps %d%n", roll, pitch, mag, s.tempC, imu.stepCount()); // Read step count, () → int
                }
                var status = imu.pollInterrupt(); // Poll interrupt status, () → int
                if ((status & (LSM6DSLFull.SOURCE_SINGLE_TAP | LSM6DSLFull.SOURCE_DOUBLE_TAP)) != 0) {
                    var tap = imu.tapStatus(); // Read tap event, () → TapStatus (count, axes, negative)
                    System.out.printf("TAP %s on axis mask %d%n", tap.count == 2 ? "double" : "single", tap.axes);
                }
                if ((status & LSM6DSLFull.SOURCE_FREE_FALL) != 0) {
                    System.out.printf("FREE FALL%n");
                }
                if ((status & LSM6DSLFull.SOURCE_ORIENTATION) != 0) {
                    System.out.printf("orientation 0x%02X%n", imu.orientation()); // Read orientation source, () → int
                }
                if (System.currentTimeMillis() - lastFifo >= 1000) {
                    lastFifo = System.currentTimeMillis();
                    var pattern = imu.fifoPattern(); // Read FIFO pattern, () → int
                    var words = imu.fifoCount(); // Read unread FIFO words, () → int
                    var data = imu.readFifo(-1); // Drain the FIFO, (words) → byte[]
                    System.out.printf("FIFO: %d words (%d bytes), pattern %d, %d sets, t=%d%n", words, data.length, pattern, data.length / 12, imu.timestamp()); // Read timestamp counter, () → int
                }
                Thread.sleep(100);
            }
        }
    }
}
