///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.temperature.Mlx90632Full

/**
 * Contactless thermometer: prints the product code and chip ID, reads the object and ambient
 * temperature once per second for 20 s, changes the emissivity to 0.95 and shows the effect, takes
 * one step-mode measurement, prints the raw RAM words and the cycle position and finally resets
 * the chip. Switching to the extended range and writing the refresh rate are skipped (they alter
 * the EEPROM / the measurement table).
 */
fun main() {
    val bus  = System.getenv().getOrDefault("I2C_BUS", "1").toInt()
    val addr = System.getenv().getOrDefault("I2C_ADDR", "0x3A").replaceFirst("^0[xX]", "").toInt(16)

    I2CConnection(bus, addr, null, null, 2).use { connection ->                                     // open I²C bus, 16-bit register addresses, (bus, address=0x3A, null, null, regBytes=2) → I2CConnection
        val sensor = Mlx90632Full(connection)                                                       // Create MLX90632 Full driver, (connection) → Mlx90632Full
        sensor.init()                                                                               // Read calibration, set brown_out, () → Unit

        // --- Identify the sensor ---
        System.out.printf("product code 0x%04X%n", sensor.productCode())                            // Read product code, () → Int
        System.out.println("chip ID " + sensor.chipId().contentToString())                          // Read chip ID, () → IntArray(3)
        System.out.println("refresh rate " + sensor.getRefreshRate() + " Hz")                       // Read refresh rate, () → Double Hz

        // --- Thermometer: 20 s, one reading per second ---
        repeat(20) {
            val t = sensor.read()                                                                   // Read temperatures, () → DoubleArray(objectC, ambientC)
            System.out.printf("object %.2f °C  ambient %.2f °C%n", t[0], t[1])
            Thread.sleep(1000)
        }

        // --- Emissivity: 1.0 → 0.95 raises the computed object temperature ---
        val before = sensor.readObject()                                                            // Read object temperature, () → Double °C
        sensor.setEmissivity(0.95)                                                                  // Set emissivity, (epsilon) → Unit
        val after = sensor.readObject()                                                             // Read object temperature, () → Double °C
        System.out.printf("emissivity %.2f: %.2f °C → %.2f °C%n", sensor.getEmissivity(), before, after) // Read emissivity, () → Double
        sensor.setEmissivity(1.0)                                                                   // Set emissivity, (epsilon) → Unit

        // --- Step mode: one measurement on demand ---
        sensor.setMode(Mlx90632Full.Mode.STEP)                                                      // Set mode, (mode) → Unit
        val t = sensor.measureOnce()                                                                // Step measurement, () → DoubleArray(objectC, ambientC)
        System.out.printf("step: object %.2f °C  ambient %.2f °C%n", t[0], t[1])
        sensor.setMode(Mlx90632Full.Mode.CONTINUOUS)                                                // Set mode, (mode) → Unit

        // --- Raw data ---
        System.out.printf("ambient only %.2f °C%n", sensor.readAmbient())                           // Read ambient temperature, () → Double °C
        System.out.println("new data " + sensor.newData())                                          // Read new_data flag, () → Boolean
        sensor.clearNewData()                                                                       // Clear new_data, () → Unit
        System.out.println("raw " + sensor.readRaw().contentToString())                             // Read raw RAM words, () → IntArray
        System.out.println("cycle position " + sensor.cyclePosition())                              // Read cycle position, () → Int
        val status = sensor.readRegister(0x3FFF)                                                    // Read register, (address) → Int
        System.out.printf("REG_STATUS 0x%04X%n", status)
        sensor.writeRegister(0x3FFF, status and 1.inv())                                            // Write register, (address, value) → Unit

        // --- Skipped: they alter the EEPROM / the measurement table ---
        // sensor.setMeasurementType(true)                                                     // Select measurement type, (extendedRange) → Unit (medical version only)
        // sensor.setRefreshRate(4.0, true)                                                    // Write refresh rate, (hertz, allowEepromWrite) → Unit

        sensor.softReset()                                                                          // Soft reset, () → Unit
        System.out.printf("after reset: object %.2f °C%n", sensor.readObject())                     // Read object temperature, () → Double °C
    }
}
