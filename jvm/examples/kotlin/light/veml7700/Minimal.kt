///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.light.Veml7700Minimal

/**
 * Minimal example: read the illuminance once a second
 * (gain ×1, 100 ms integration time, power saving off).
 */
fun main() {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, Veml7700Minimal.DEFAULT_ADDRESS).use { connection ->                        // open I²C bus, device address, (bus, address=0x10) → I2CConnection
        val sensor = Veml7700Minimal(connection)                                                   // construct driver, (connection) → Veml7700Minimal
        for (i in 0 until 20) {
            println("%.2f lx".format(sensor.readLux()))                                            // Read illuminance, () → Double lx
            Thread.sleep(1000)
        }
    }
}
