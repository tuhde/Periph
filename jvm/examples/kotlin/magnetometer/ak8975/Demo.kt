///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.magnetometer.AK8975Full
import kotlin.math.sqrt

fun main() {
    val bus  = System.getenv().getOrDefault("I2C_BUS", "1").toInt()
    val addr = System.getenv().getOrDefault("I2C_ADDR", "0x0C").replaceFirst("^0[xX]", "").toInt(16)

    I2CConnection(bus, addr).use { connection ->
        val sensor = AK8975Full(connection)                                                         // Create AK8975 driver, (connection) → AK8975Full
        sensor.init()                                                                               // Check WIA, read the fuse-ROM sensitivity, () → Unit

        // --- Identity ---
        println("WIA 0x%02x  INFO 0x%02x  ASA %s".format(sensor.whoAmI(), sensor.info(),            // Device ID, () → Int / AKM information, () → Int
            sensor.readSensitivity().toList()))                                                     // Fuse-ROM values, () → IntArray {asax, asay, asaz}

        // --- Self-test ---
        // The internal magnetic source must give |X|, |Y| <= 100 and -1000 <= Z <= -300 counts.
        val st = sensor.selfTest()                                                                  // Self-test, () → DoubleArray {passed 1/0, x, y, z}
        println("self-test " + (if (st[0] == 1.0) "PASSED" else "FAILED") + " " + st.toList())

        // --- Hard-iron calibration ---
        // Rotate the board slowly in all directions for 10 s.
        println("rotate the board for 10 s ...")
        println("offset " + sensor.calibrate(10.0).toList())                                        // Min/max calibration, (seconds) → DoubleArray {x, y, z} µT

        // --- Digital compass: 5 Hz for 20 s ---
        for (i in 0 until 100) {
            val f = sensor.readField()                                                              // Measure magnetic field, () → DoubleArray {x, y, z} µT
            val heading = sensor.heading(0.0)                                                       // Compass heading, (declinationDeg) → Double degrees
            if (i % 5 == 0) println("%6.1f uT  heading %5.1f deg".format(sqrt(f[0] * f[0] + f[1] * f[1] + f[2] * f[2]), heading))
            Thread.sleep(200)
        }

        // --- Status flags: DRDY clears when ST2 is read ---
        sensor.readField()
        println("flags " + sensor.readStatus().toList())                                            // Status flags, () → BooleanArray {drdy, hofl, derr}
        println("after reading ST2 " + sensor.readStatus().toList())

        // --- DRDY interrupt (pin if wired, else polled every 5 ms) ---
        println("pollInterrupt " + sensor.pollInterrupt())                                          // DRDY flag, () → Boolean
        sensor.onInterrupt({ x, y, z -> println("DRDY  %.1f %.1f %.1f uT".format(x, y, z)) })       // Subscribe to DRDY, (callback(x, y, z)) → Unit
        Thread.sleep(1000)
        sensor.offInterrupt()                                                                       // Unsubscribe, () → Unit
        sensor.setOffset(0.0, 0.0, 0.0)                                                             // Hard-iron offset, (x, y, z µT) → Unit
        println("offset " + sensor.getOffset().toList())                                            // Hard-iron offset, () → DoubleArray {x, y, z} µT
        sensor.powerDown()                                                                          // Power-down mode, () → Unit
    }
}
