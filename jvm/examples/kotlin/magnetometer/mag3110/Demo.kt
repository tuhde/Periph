///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.magnetometer.MAG3110Full
import kotlin.math.sqrt

fun main() {
    val bus  = System.getenv().getOrDefault("I2C_BUS", "1").toInt()
    val addr = System.getenv().getOrDefault("I2C_ADDR", "0x0E").replaceFirst("^0[xX]", "").toInt(16)

    I2CConnection(bus, addr).use { connection ->
        val sensor = MAG3110Full(connection)                                                         // Create MAG3110 driver, (connection) → MAG3110Full
        sensor.init()                                                                               // Check WHO_AM_I, start 80 Hz / OSR 16 with automatic sensor resets, () → Unit

        // --- Identity and die temperature ---
        val id = sensor.whoAmI()                                                                    // Device ID, () → Int (0xC4)
        val temp = sensor.readTemperature()                                                         // Die temperature, () → Double °C
        println("WHO_AM_I 0x%02X  die temperature %.0f C".format(id, temp))

        // --- Hard-iron calibration ---
        // Rotate the board slowly through all orientations: 800 samples at 80 Hz take 10 s.
        println("rotate the board for 10 s ...")
        val off = sensor.calibrateOffsets(800)                                                      // Hard-iron calibration, (samples = 100) → IntArray {x, y, z} counts
        println("stored offsets ${off.contentToString()} counts")

        // --- Compass: every 200 ms for 20 s ---
        // The Earth's field is 25–65 µT depending on the location.
        repeat(100) {
            val f = sensor.readField()                                                              // Read magnetic field, () → DoubleArray {x, y, z} µT
            val heading = sensor.heading()                                                          // Compass heading, () → Double degrees 0–360
            println("%6.1f uT  heading %5.1f deg".format(sqrt(f[0] * f[0] + f[1] * f[1] + f[2] * f[2]), heading))
            Thread.sleep(200)
        }

        // --- Triggered measurement from STANDBY ---
        // The chip measures once and drops back to STANDBY (only the digital blocks stay powered).
        sensor.standby()                                                                            // STANDBY, () → Unit
        println("triggered ${sensor.trigger().contentToString()}")                                  // Triggered measurement, () → DoubleArray {x, y, z} µT
        sensor.active()                                                                             // ACTIVE, () → Unit

        // --- Magnetic sensor reset ---
        // Restores operation after a field above ±1000 µT (e.g. a magnet held close).
        sensor.sensorReset()                                                                        // Magnetic sensor reset, () → Unit
        println("after reset ${sensor.readField().contentToString()}")
    }
}
