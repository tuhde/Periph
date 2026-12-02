///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-kotlin:1.6.1

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.magnetometer.AK8975Full

fun main() {
    val bus  = System.getenv().getOrDefault("I2C_BUS", "1").toInt()
    val addr = System.getenv().getOrDefault("I2C_ADDR", "0x0C").replaceFirst("^0[xX]", "").toInt(16)

    I2CConnection(bus, addr).use { connection ->
        // Address 0x0C + (CAD1 << 1 | CAD0); the CSB pin must be tied to VID for I²C.
        val sensor = AK8975Full(connection)                                                         // Create AK8975 driver, (connection) → AK8975Full
        sensor.init()                                                                               // Check WIA, read the fuse-ROM sensitivity, () → Unit
        // The chip stays in power-down; every read starts a single measurement.

        println("WIA 0x%02x  INFO 0x%02x".format(sensor.whoAmI(), sensor.info()))                   // Device ID, () → Int / AKM device information, () → Int
        println(sensor.readSensitivity().toList())                                                  // Fuse-ROM sensitivity values, () → IntArray {asax, asay, asaz}
        println(sensor.readField().toList())                                                        // Measure magnetic field, () → DoubleArray {x, y, z} µT
        // Single measurement (CNTL = 0x01), waits for DRDY (≤ 9 ms); throws on HOFL / DERR / timeout.
        println(sensor.readRaw().toList())                                                          // Raw counts, () → IntArray {x, y, z}
        // Signed counts without the sensitivity adjustment.
        println(sensor.readStatus().toList())                                                       // Status flags, () → BooleanArray {drdy, hofl, derr}
        // Reading ST2 clears DRDY.
        println(sensor.heading(2.5))                                                                // Compass heading, (declinationDeg) → Double degrees 0–360
        // Board flat: atan2(y, x) plus the declination.
        println(sensor.selfTest().toList())                                                         // Self-test, () → DoubleArray {passed 1/0, x, y, z}
        // Internal magnetic source; passes for |X|, |Y| ≤ 100 and −1000 ≤ Z ≤ −300 counts.
        sensor.setOffset(1.0, -2.0, 0.5)                                                            // Hard-iron offset, (x, y, z µT) → Unit
        println(sensor.getOffset().toList())                                                        // Hard-iron offset, () → DoubleArray {x, y, z} µT
        sensor.setOffset(0.0, 0.0, 0.0)
        println(sensor.calibrate(5.0).toList())                                                     // Min/max calibration, (seconds) → DoubleArray {x, y, z} µT
        // Rotate the board while it runs; the offset is stored and subtracted by readField.
        println(sensor.pollInterrupt())                                                             // DRDY flag, () → Boolean
        sensor.onInterrupt({ x, y, z -> println("DRDY %.1f %.1f %.1f".format(x, y, z)) })           // Subscribe to DRDY, (callback(x, y, z)) → Unit
        // Rising edge on connection.intPin(), otherwise polled every 5 ms.
        Thread.sleep(1000)
        sensor.offInterrupt()                                                                       // Unsubscribe, () → Unit
        sensor.powerDown()                                                                          // Power-down mode, () → Unit
        // sensor.disableI2c(true)                                                                  // Disable I²C until power cycle, (confirm) → Unit
        // Irreversible without a power cycle.
    }
}
