///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.magnetometer.IST8310Full

fun main() {
    val bus  = System.getenv().getOrDefault("I2C_BUS", "1").toInt()
    val addr = System.getenv().getOrDefault("I2C_ADDR", "0x0E").replaceFirst("^0[xX]", "").toInt(16)

    I2CConnection(bus, addr).use { connection ->
        // Address 0x0C + CAD pins: 0x0C (both VSS) … 0x0F (both VDD); floating CAD pins give 0x0E.
        val sensor = IST8310Full(connection)                                                        // Create IST8310 driver, (connection, rstPin = null) → IST8310Full
        sensor.init()                                                                               // Check WAI, set 16× averaging and normal pulse duration, () → Unit

        println("WAI 0x%02x".format(sensor.whoAmI()))                                               // Device ID, () → Int (0x10)
        println(sensor.readField().toList())                                                        // Measure magnetic field, () → DoubleArray {x, y, z} µT
        // Single measurement (CNTL1 = 0x01), waits for DRDY (≤ 50 ms); throws IST8310Exception on timeout.
        println(sensor.readRaw().toList())                                                          // Raw counts, () → IntArray {x, y, z}
        // Signed 16-bit counts, 3.3 LSB/µT.
        println(sensor.heading(2.5))                                                                // Compass heading, (declinationDeg = 0.0) → Double degrees 0–360
        // Sensor plane level: atan2(y, x) plus the declination.
        println(sensor.dataReady())                                                                 // DRDY flag, () → Boolean
        println(sensor.dataOverrun())                                                               // Data-overrun flag, () → Boolean
        sensor.setAveraging(4, 4)                                                                   // Averaging, (xzSamples, ySamples: 1/2/4/8/16) → Unit
        // More samples lower the noise at the cost of a longer measurement.
        sensor.setOffset(1.0, -2.0, 0.5)                                                            // Hard-iron offset, (x, y, z µT) → Unit
        println(sensor.getOffset().toList())                                                        // Hard-iron offset, () → DoubleArray {x, y, z} µT
        sensor.setOffset(0.0, 0.0, 0.0)
        println(sensor.calibrate(5.0).toList())                                                     // Min/max calibration, (seconds = 10.0) → DoubleArray {x, y, z} µT
        // Rotate the board while it runs; the offset is stored and subtracted by readField.
        sensor.softReset()                                                                          // Software reset, () → Unit
        // CNTL2 SRST, waits 50 ms and re-applies the defaults (16× averaging).
        // sensor.resetPin()                                                                        // Pulse RSTN, () → Unit
        // Needs an OutputPin on RSTN passed as rstPin to the constructor.
    }
}
