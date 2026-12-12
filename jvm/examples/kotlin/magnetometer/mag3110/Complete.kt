///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-kotlin:1.7.0

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.magnetometer.MAG3110Full

fun main() {
    val bus  = System.getenv().getOrDefault("I2C_BUS", "1").toInt()
    val addr = System.getenv().getOrDefault("I2C_ADDR", "0x0E").replaceFirst("^0[xX]", "").toInt(16)

    I2CConnection(bus, addr).use { connection ->
        // The FXMS3110CD variant answers at 0x0F; the same driver works there.
        val sensor = MAG3110Full(connection)                                                         // Create MAG3110 driver, (connection) → MAG3110Full
        sensor.init()                                                                               // Check WHO_AM_I, start 80 Hz / OSR 16 with automatic sensor resets, () → Unit
        // Defaults: CTRL_REG1 = 0x01 (ACTIVE, 80 Hz, OSR 16), CTRL_REG2 = 0x80 (AUTO_MRST_EN).

        println("WHO_AM_I 0x%02X".format(sensor.whoAmI()))                                          // Device ID, () → Int (0xC4)
        println(sensor.readField().contentToString())                                               // Read magnetic field, () → DoubleArray {x, y, z} µT
        // Waits for ZYXDR, then burst-reads OUT_X_MSB … OUT_Z_LSB; 0.10 µT/LSB.
        println(sensor.readRaw().contentToString())                                                 // Raw counts, () → IntArray {x, y, z}
        // Signed 16-bit counts; ±10000 counts = ±1000 µT.
        println(sensor.heading())                                                                   // Compass heading, () → Double degrees 0–360
        // atan2(y, x); the board must be level (no tilt compensation).
        println(sensor.readTemperature())                                                           // Die temperature, () → Double °C
        // 1 °C/LSB with an untrimmed offset.
        println("DR_STATUS 0x%02X".format(sensor.readStatus()))                                     // DR_STATUS, () → Int
        println(sensor.pollInterrupt())                                                             // ZYXDR flag, () → Boolean
        sensor.setRate(10.0, 32)                                                                    // Data rate, (odrHz, oversampling = 16: 16/32/64/128) → Unit
        // Nearest ODR = 80 / 2^(DR + OS) Hz; the chip passes through STANDBY.
        println(sensor.getRate().contentToString())                                                 // Data rate, () → DoubleArray {odrHz, oversampling}
        sensor.setRate(80.0)
        sensor.setFastRead(true)                                                                    // Fast read, (on) → Unit
        // Only the MSB registers are read: 256 counts (25.6 µT) resolution.
        println(sensor.readRaw().contentToString())
        sensor.setFastRead(false)
        sensor.setOffsets(100, -200, 50)                                                            // User offsets, (x, y, z counts ±10000) → Unit
        println(sensor.getOffsets().contentToString())                                              // User offsets, () → IntArray {x, y, z} counts
        sensor.setOffsets(0, 0, 0)
        sensor.setRawMode(true)                                                                     // Raw mode, (raw) → Unit
        // RAW = 1 ignores the user offsets (the factory calibration stays applied).
        sensor.setRawMode(false)
        println(sensor.calibrateOffsets(200).contentToString())                                     // Hard-iron calibration, (samples = 100) → IntArray {x, y, z} counts
        // Rotate the board while it samples; (max + min) / 2 is stored in the offset registers.
        sensor.standby()                                                                            // STANDBY, () → Unit
        println(sensor.trigger().contentToString())                                                 // Triggered measurement, () → DoubleArray {x, y, z} µT
        // One measurement from STANDBY (TM = 1); the chip returns to STANDBY.
        sensor.active()                                                                             // ACTIVE, () → Unit
        sensor.sensorReset()                                                                        // Magnetic sensor reset, () → Unit
        // Mag_RST: restores the sensor after a field above full scale; waits until it self-clears.
        sensor.onInterrupt({ x, y, z -> println("INT1 %.1f %.1f %.1f".format(x, y, z)) })          // Data-ready callback, (callback, intPin = connection.intPin()) → Unit
        // Uses connection.intPin() on INT1 when present, otherwise polls at the ODR period.
        Thread.sleep(100)
        sensor.offInterrupt()                                                                       // Stop callbacks, () → Unit
    }
}
