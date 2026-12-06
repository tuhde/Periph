///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.temperature.TMP007Minimal

fun main() {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, TMP007Minimal.DEFAULT_ADDRESS).use { connection ->  // open I²C bus, device address, (bus, address=0x40) → I2CConnection
        val sensor = TMP007Minimal(connection)                             // construct driver, checks DEVICE_ID == 0x0078, (connection) → TMP007Minimal

        repeat(10) {
            val obj = sensor.objectTemperature()                           // Read object temperature, () → Double °C
            val die = sensor.dieTemperature()                              // Read die temperature, () → Double °C
            println("object %.3f °C, die %.3f °C".format(obj, die))
            Thread.sleep(1000)
        }
    }
}
