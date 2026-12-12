///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-kotlin:1.7.0

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.temperature.Mlx90632Minimal

fun main() {
    val bus  = System.getenv().getOrDefault("I2C_BUS", "1").toInt()
    val addr = System.getenv().getOrDefault("I2C_ADDR", "0x3A").replaceFirst("^0[xX]", "").toInt(16)

    I2CConnection(bus, addr, null, null, 2).use { connection ->                                     // open I²C bus, 16-bit register addresses, (bus, address=0x3A, null, null, regBytes=2) → I2CConnection
        val sensor = Mlx90632Minimal(connection)                                                    // Create MLX90632 driver, (connection) → Mlx90632Minimal
        sensor.init()                                                                               // Read calibration, set brown_out, () → Unit

        while (true) {
            val t = sensor.read()                                                                   // Read temperatures, () → DoubleArray(objectC, ambientC)
            System.out.printf("object %.2f °C  ambient %.2f °C%n", t[0], t[1])
            Thread.sleep(1000)
        }
    }
}
