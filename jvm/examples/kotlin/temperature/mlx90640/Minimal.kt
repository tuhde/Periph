///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-kotlin:1.7.0

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.temperature.Mlx90640Minimal

fun main() {
    val bus  = System.getenv().getOrDefault("I2C_BUS", "1").toInt()
    val addr = System.getenv().getOrDefault("I2C_ADDR", "0x33").replaceFirst("^0[xX]".toRegex(), "").toInt(16)

    I2CConnection(bus, addr, null, null, 2).use { connection ->                                     // open I²C bus, 16-bit register addresses, (bus, address=0x33, null, null, regBytes=2) → I2CConnection
        val sensor = Mlx90640Minimal(connection)                                                    // Create MLX90640 driver, (connection) → Mlx90640Minimal
        sensor.init()                                                                               // Read the EEPROM calibration, () → Unit

        while (true) {
            val frame = sensor.readFrame()                                                          // Read frame, () → DoubleArray(768) °C, row-major 24 × 32
            val valid = frame.filter { !it.isNaN() }
            val ambient = sensor.readAmbient()                                                      // Read ambient, () → Double °C
            System.out.printf("min %.1f °C  max %.1f °C  centre %.1f °C  ambient %.1f °C%n",
                valid.min(), valid.max(), frame[12 * 32 + 16], ambient)
        }
    }
}
