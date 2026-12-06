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

        gyro.configure(200.0, 500, 0, false)                       // Configure ADC, (odr Hz, fullScale dps, bandwidth 0-2, doubleRange) → Unit
        // sets ODR=200 Hz, full scale=±500 dps, LPF widest, FS_DOUBLE off

        gyro.setHighPass(true, 1)                                  // Set high-pass filter, (enable, cutoff 0-3) → Unit
        // enables the HPF with cutoff code 1

        gyro.setFifo(FXAS21002CFull.FIFO_CIRCULAR, 16)             // Configure FIFO, (mode "off"/"circular"/"stop", watermark 0-32) → Unit
        // circular buffer with a watermark flag at 16 samples

        gyro.setRateThreshold(100.0, "xyz", 5, true, false)        // Set rate threshold, (thresholdDps, axes, count, latch, clearOnBelow) → Unit
        // flags |rate| above 100 dps on any axis for 5 samples, latched

        gyro.setInterruptPin(false, false)                         // Set INT pin electrical mode, (activeHigh, openDrain) → Unit
        // INT pins active-low push-pull

        gyro.enableInterrupt(FXAS21002CFull.SOURCE_RATE_THRESHOLD, 1) // Enable interrupt source, (source, pin 1/2) → Unit
        // routes the rate-threshold event to INT1

        gyro.setWrapToOne(false)                                   // Set auto-increment wrap, (enable) → Unit
        // register pointer wraps to STATUS after OUT_Z_LSB

        println("WHO_AM_I: 0x%02X".format(gyro.whoAmI()))          // Read WHO_AM_I, () → Int
        // returns 0xD7

        println("temperature: ${gyro.temperature()} degC")         // Read temperature, () → Int °C
        println("status: 0x%02X".format(gyro.readStatus()))        // Read DR_STATUS, () → Int

        while (true) {
            if (gyro.dataReady()) {                                // Check data ready, () → Boolean
                val w = gyro.gyro()                                // Read angular rate, () → [x, y, z] rad/s
                val d = gyro.gyroDps()                             // Read angular rate, () → [x, y, z] deg/s
                val r = gyro.gyroRaw()                             // Read raw counts, () → [x, y, z]
                println("rad/s=(%.3f,%.3f,%.3f) dps=(%.1f,%.1f,%.1f) raw=(%d,%d,%d)".format(
                    w[0], w[1], w[2], d[0], d[1], d[2], r[0], r[1], r[2]))
                if (gyro.fifoCount() >= 16) {                      // Read FIFO sample count, () → Int
                    println("FIFO: ${gyro.readFifo().size} samples") // Drain the FIFO, () → List<[x, y, z]> rad/s
                }
                val flags = gyro.pollInterrupt()                   // Read interrupt sources, () → Int
                if (flags and FXAS21002CFull.SOURCE_RATE_THRESHOLD != 0) {
                    println("rate threshold: 0x%02X".format(gyro.readRateThreshold())) // Read RT_SRC (clears latch), () → Int
                }
            }
        }
    }
}
