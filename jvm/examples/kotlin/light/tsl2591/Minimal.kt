///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-kotlin:1.7.0

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.light.Tsl2591Minimal

fun main() {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, Tsl2591Minimal.DEFAULT_ADDRESS).use { connection ->                         // open I²C bus, device address, (bus, address=0x29) → I2CConnection
        val sensor = Tsl2591Minimal(connection)                                                    // construct driver, (connection) → Tsl2591Minimal
        for (i in 0 until 10) {
            println("%.2f lx".format(sensor.read()))                                               // Read illuminance, () → double lux
            Thread.sleep(1000)
        }
    }
}
