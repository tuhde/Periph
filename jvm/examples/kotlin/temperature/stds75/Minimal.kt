///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.temperature.STDS75Minimal

fun main() {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, STDS75Minimal.DEFAULT_ADDRESS).use { connection ->                              // open I²C bus, device address, (bus, address=0x48) → I2CConnection
        val sensor = STDS75Minimal(connection)                                                         // construct driver (no bus access), (connection) → STDS75Minimal

        repeat(10) {
            val t = sensor.readTemperature()                                                          // Read temperature, () → double °C
            println("%.3f °C".format(t))
            Thread.sleep(1000)
        }
    }
}
