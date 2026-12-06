///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.magnetometer.IST8310Minimal

fun main() {
    val bus  = System.getenv().getOrDefault("I2C_BUS", "1").toInt()
    val addr = System.getenv().getOrDefault("I2C_ADDR", "0x0E").replaceFirst("^0[xX]", "").toInt(16)

    I2CConnection(bus, addr).use { connection ->
        val sensor = IST8310Minimal(connection)                                                      // Create IST8310 driver, (connection) → IST8310Minimal
        sensor.init()                                                                               // Check WAI, set 16× averaging and normal pulse duration, () → Unit

        while (true) {
            val f = sensor.readField()                                                              // Measure magnetic field, () → DoubleArray {x, y, z} µT
            println("X=%.1f uT  Y=%.1f uT  Z=%.1f uT".format(f[0], f[1], f[2]))
            Thread.sleep(200)
        }
    }
}
