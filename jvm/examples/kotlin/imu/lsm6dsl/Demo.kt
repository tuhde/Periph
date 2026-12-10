///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.imu.LSM6DSLFull

fun main() {
    val bus  = System.getenv().getOrDefault("I2C_BUS", "1").toInt()
    val addr = System.getenv().getOrDefault("I2C_ADDR", "0x6A").replaceFirst("^0[xX]", "").toInt(16)

    I2CConnection(bus, addr).use { connection ->
        val imu = LSM6DSLFull(connection) // Create LSM6DSL driver, (connection) → void

        // --- Built-in self-tests ---
        // The self-tests need the board lying still; the chip is reset afterwards so
        // the sensors return to their default configuration.
        val accelTest = imu.selfTestAccel() // Run accel self-test, () → SelfTestResult (passed, values m/s²)
        println("accel self-test: %s".format((if (accelTest.passed) "PASS" else "FAIL")))
        val gyroTest = imu.selfTestGyro() // Run gyro self-test, () → SelfTestResult (passed, values rad/s)
        println("gyro self-test: %s".format((if (gyroTest.passed) "PASS" else "FAIL")))
        imu.reset() // Soft reset, () → void

        // --- Configure ±4 g / ±500 dps at 416 Hz ---
        // 416 Hz suits tap detection; the gyroscope LPF1 keeps the noise
        // bandwidth down and the timestamp counts in 6.4 ms steps.
        imu.configureAccel(1, 6, false) // Configure accelerometer, (fullScale, odr, lowPower) → void
        imu.configureGyro(2, 6, false) // Configure gyroscope, (fullScale, odr, lowPower) → void
        imu.configureGyroFilters(true, 1, false, 0) // Configure gyro filters, (lpf1, bandwidth, highPass, hpCutoff) → void
        imu.enableTimestamp(true, false) // Enable timestamp counter, (enabled, highResolution) → void

        // --- Motion events ---
        // Steps, single/double taps, free fall and orientation changes are all
        // read back through pollInterrupt(); the latched flags clear on read.
        imu.configurePedometer(16, false, 6, 6) // Configure pedometer, (threshold, use4g, debounceTime, debounceSteps) → void
        imu.enablePedometer(true) // Enable pedometer, (enabled) → void
        imu.configureTap(1.0, 0x07, 1, 1, 3, true) // Configure tap, (thresholdG, axes, shock, quiet, duration, doubleTap) → void
        imu.configureFreeFall(312, 3) // Configure free fall, (thresholdMg, duration) → void
        imu.configureOrientation(80, false) // Configure orientation, (thresholdDeg, fourD) → void
        imu.configureInterruptPins(false, false, true, false, false) // Configure interrupt pads, (activeLow, openDrain, latched, pulsedDataReady, allOnInt1) → void

        // --- Stream into the FIFO ---
        // Continuous mode with a watermark of 60 words is drained once per second;
        // with both sensors undecimated every sample is a 6-word set (gyro XYZ, accel XYZ).
        imu.configureFifo(6, 4, 1, 1, 60, false, false) // Configure FIFO, (mode, odr, gyroDecimation, accelDecimation, watermark, stopOnThreshold, temperature) → void
        Thread.sleep(200)

        var lastFifo = System.currentTimeMillis()
        for (i in 0 until 600) {
            val ready = imu.dataReady() // Check for new data, () → boolean[] (accel, gyro, temp)
            if (ready[0] && ready[1]) {
                val s = imu.readAll() // Read one coherent sample, () → Sample (accel m/s², gyro rad/s, tempC °C)
                val roll = Math.toDegrees(Math.atan2(s.accel[1], s.accel[2]))
                val pitch = Math.toDegrees(Math.atan2(-s.accel[0], Math.hypot(s.accel[1], s.accel[2])))
                val mag = Math.sqrt(s.gyro[0] * s.gyro[0] + s.gyro[1] * s.gyro[1] + s.gyro[2] * s.gyro[2])
                println("roll %6.1f pitch %6.1f |gyro| %.3f rad/s  %.1f C  steps %d".format(roll, pitch, mag, s.tempC, imu.stepCount())) // Read step count, () → int
            }
            val status = imu.pollInterrupt() // Poll interrupt status, () → int
            if ((status and (LSM6DSLFull.SOURCE_SINGLE_TAP or LSM6DSLFull.SOURCE_DOUBLE_TAP)) != 0) {
                val tap = imu.tapStatus() // Read tap event, () → TapStatus (count, axes, negative)
                println("TAP %s on axis mask %d".format(if (tap.count == 2) "double" else "single", tap.axes))
            }
            if ((status and LSM6DSLFull.SOURCE_FREE_FALL) != 0) {
                println("FREE FALL")
            }
            if ((status and LSM6DSLFull.SOURCE_ORIENTATION) != 0) {
                println("orientation 0x%02X".format(imu.orientation())) // Read orientation source, () → int
            }
            if (System.currentTimeMillis() - lastFifo >= 1000) {
                lastFifo = System.currentTimeMillis()
                val pattern = imu.fifoPattern() // Read FIFO pattern, () → int
                val words = imu.fifoCount() // Read unread FIFO words, () → int
                val data = imu.readFifo(-1) // Drain the FIFO, (words) → byte[]
                println("FIFO: %d words (%d bytes), pattern %d, %d sets, t=%d".format(words, data.size, pattern, data.size / 12, imu.timestamp())) // Read timestamp counter, () → int
            }
            Thread.sleep(100)
        }
    }
}
