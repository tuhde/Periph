///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-kotlin:1.7.0

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.light.Vcnl4040Minimal

fun main() {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, Vcnl4040Minimal.DEFAULT_ADDRESS).use { connection ->                        // open I²C bus, device address, (bus, address=0x60) → I2CConnection
        val sensor = Vcnl4040Minimal(connection)                                                   // construct driver, (connection) → Vcnl4040Minimal
        for (i in 0 until 50) {
            val proximity = sensor.readProximity()                                                 // Read proximity, () → int counts
            val lux = sensor.readLux()                                                             // Read ambient light, () → double lux
            println("proximity %d  %.1f lx".format(proximity, lux))
            Thread.sleep(200)
        }
    }
}
