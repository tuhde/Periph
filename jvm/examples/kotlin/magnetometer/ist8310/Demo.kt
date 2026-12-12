///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-kotlin:1.7.0

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.magnetometer.IST8310Full

fun main() {
    val bus  = System.getenv().getOrDefault("I2C_BUS", "1").toInt()
    val addr = System.getenv().getOrDefault("I2C_ADDR", "0x0E").replaceFirst("^0[xX]", "").toInt(16)

    I2CConnection(bus, addr).use { connection ->
        val sensor = IST8310Full(connection)                                                        // Create IST8310 driver, (connection, rstPin = null) → IST8310Full
        sensor.init()                                                                               // Check WAI, set 16× averaging and normal pulse duration, () → Unit

        // --- Identity ---
        println("WAI 0x%02x".format(sensor.whoAmI()))                                               // Device ID, () → Int (0x10)

        // --- Hard-iron calibration ---
        // Rotate the board slowly through all orientations for 10 s.
        println("rotate the board for 10 s ...")
        println("offset " + sensor.calibrate(10.0).toList())                                        // Min/max calibration, (seconds = 10.0) → DoubleArray {x, y, z} µT
        println("stored " + sensor.getOffset().toList())                                            // Hard-iron offset, () → DoubleArray {x, y, z} µT

        // --- Digital compass: 5 Hz for 20 s ---
        for (i in 0 until 100) {
            val f = sensor.readField()                                                              // Measure magnetic field, () → DoubleArray {x, y, z} µT
            val heading = sensor.heading(0.0)                                                       // Compass heading, (declinationDeg = 0.0) → Double degrees
            if (i % 5 == 0) println("%6.1f uT  heading %5.1f deg".format(Math.sqrt(f[0] * f[0] + f[1] * f[1] + f[2] * f[2]), heading))
            Thread.sleep(200)
        }

        // --- Averaging and noise at rest ---
        // Keep the board still: the spread of 20 raw X readings shrinks with more averaging.
        for (n in listOf(1, 4, 16)) {
            sensor.setAveraging(n, n)                                                               // Averaging, (xzSamples, ySamples: 1/2/4/8/16) → Unit
            val xs = List(20) { sensor.readRaw()[0] }                                               // Raw counts, () → IntArray {x, y, z}
            println("%2dx averaging: X spread %d counts".format(n, xs.max() - xs.min()))
        }

        // --- Status flags ---
        println("data ready ${sensor.dataReady()} overrun ${sensor.dataOverrun()}")                 // DRDY flag, () → Boolean / DOR flag, () → Boolean

        // --- Soft reset restores the defaults (16x averaging) ---
        sensor.softReset()                                                                          // Software reset, () → Unit
        sensor.setOffset(0.0, 0.0, 0.0)                                                             // Hard-iron offset, (x, y, z µT) → Unit
        println("after reset " + sensor.readField().toList())
        // resetPin() pulses RSTN instead; it needs an OutputPin passed as rstPin.
    }
}
