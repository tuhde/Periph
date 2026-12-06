///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.magnetometer.AK8975Minimal

fun main() {
    val bus  = System.getenv().getOrDefault("I2C_BUS", "1").toInt()
    val addr = System.getenv().getOrDefault("I2C_ADDR", "0x0C").replaceFirst("^0[xX]", "").toInt(16)

    I2CConnection(bus, addr).use { connection ->
        val sensor = AK8975Minimal(connection)                                                      // Create AK8975 driver, (connection) → AK8975Minimal
        sensor.init()                                                                               // Check WIA, read the fuse-ROM sensitivity, () → Unit

        while (true) {
            val f = sensor.readField()                                                              // Measure magnetic field, () → DoubleArray {x, y, z} µT
            println("X=%.1f uT  Y=%.1f uT  Z=%.1f uT".format(f[0], f[1], f[2]))
            Thread.sleep(200)
        }
    }
}
