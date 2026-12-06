///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.light.Veml6075Minimal

/**
 * Minimal example: read UVA, UVB and the UV index once a second
 * (100 ms integration, normal dynamic, continuous mode).
 */
fun main() {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, Veml6075Minimal.DEFAULT_ADDRESS).use { connection ->                        // open I²C bus, device address, (bus, address=0x10) → I2CConnection
        val sensor = Veml6075Minimal(connection)                                                   // construct driver, (connection) → Veml6075Minimal
        for (i in 0 until 20) {
            val r = sensor.read()                                                                  // Read UV, () → Reading(uva, uvb, uvIndex)
            println("UVA %d  UVB %d  UV index %.2f".format(r.uva, r.uvb, r.uvIndex))
            Thread.sleep(1000)
        }
    }
}
