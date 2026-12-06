///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.0-SNAPSHOT
//DEPS it.uhde:periph-kotlin:1.0-SNAPSHOT

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.gyroscope.FXAS21002CFull

fun main() {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1
    I2CConnection(bus, 0x20).use { conn ->
        val gyro = FXAS21002CFull(conn)                            // Create FXAS21002C driver, (connection)

        // --- Configure for a yaw integrator at 200 Hz, ±500 dps ---
        // 200 Hz gives a 5 ms integration step; ±500 dps leaves headroom for brisk
        // hand rotation; LPF code 0 keeps the widest bandwidth.
        gyro.configure(200.0, 500, 0, false)                       // Configure ADC, (odr Hz, fullScale dps, bandwidth 0-2, doubleRange) → Unit

        // --- Calibrate the zero-rate offset (keep the device still) ---
        // Averaging 200 samples (1 s) gives the per-axis bias to subtract later.
        println("Calibrating, keep the device stationary...")
        val sum = DoubleArray(3)
        repeat(200) {
            while (!gyro.dataReady()) { }                          // Check data ready, () → Boolean
            val w = gyro.gyro()                                    // Read angular rate, () → [x, y, z] rad/s
            for (k in 0..2) sum[k] += w[k]
        }
        val offZ = sum[2] / 200
        println("offsets: x=%.5f y=%.5f z=%.5f rad/s".format(sum[0] / 200, sum[1] / 200, offZ))

        // --- Integrate yaw for 10 s, flag shakes ---
        // Accumulate the offset-corrected z rate over the measured step time and print
        // the angle once per second. A vector magnitude above 3 rad/s prints SHAKE.
        var yaw = 0.0
        var last = System.nanoTime()
        var nextPrint = last + 1_000_000_000L
        val end = last + 10_000_000_000L
        while (last < end) {
            if (gyro.dataReady()) {
                val w = gyro.gyro()
                val now = System.nanoTime()
                yaw += (w[2] - offZ) * (now - last) * 1e-9
                last = now
                if (Math.sqrt(w[0] * w[0] + w[1] * w[1] + w[2] * w[2]) > 3.0) {
                    println("SHAKE")
                }
                if (now >= nextPrint) {
                    println("yaw = %.3f rad".format(yaw))
                    nextPrint += 1_000_000_000L
                }
            }
        }

        // --- Rate-threshold events ---
        // Trigger at 100 dps on all axes with a 5-sample debounce and report the events
        // through pollInterrupt for 5 s.
        gyro.setRateThreshold(100.0, "xyz", 5, true, false)       // Set rate threshold, (thresholdDps, axes, count, latch, clearOnBelow) → Unit
        gyro.enableInterrupt(FXAS21002CFull.SOURCE_RATE_THRESHOLD, 1) // Enable interrupt source, (source, pin 1/2) → Unit
        val until = System.nanoTime() + 5_000_000_000L
        while (System.nanoTime() < until) {
            if (gyro.pollInterrupt() and FXAS21002CFull.SOURCE_RATE_THRESHOLD != 0) { // Read interrupt sources, () → Int
                println("rate threshold event: RT_SRC=0x%02X".format(gyro.readRateThreshold())) // Read RT_SRC (clears latch), () → Int
            }
            Thread.sleep(50)
        }
        gyro.disableInterrupt(FXAS21002CFull.SOURCE_RATE_THRESHOLD) // Disable interrupt source, (source) → Unit

        // --- Temperature and self-test ---
        // The temperature sensor is 1 degC/LSB; the self-test needs a stationary device.
        println("temperature: ${gyro.temperature()} degC")        // Read temperature, () → Int °C
        val st = gyro.selfTest()                                   // Run self-test, () → [dx, dy, dz] count deltas
        println("self-test deltas: x=${st[0]} y=${st[1]} z=${st[2]}")

        // --- Drain the FIFO in circular mode ---
        // Let the FIFO fill for 100 ms, then read everything it holds.
        gyro.setFifo(FXAS21002CFull.FIFO_CIRCULAR, 0)              // Configure FIFO, (mode, watermark 0-32) → Unit
        Thread.sleep(100)
        println("FIFO holds ${gyro.fifoCount()} samples")          // Read FIFO sample count, () → Int
        println("drained ${gyro.readFifo().size} samples")         // Drain the FIFO, () → List<[x, y, z]> rad/s
        gyro.setFifo(FXAS21002CFull.FIFO_OFF, 0)
    }
}
