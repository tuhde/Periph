///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-kotlin:1.6.1

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.light.Veml6070Minimal

fun main() {
    val bus = System.getenv().getOrDefault("I2C_BUS", "1").toInt()

    I2CConnection(bus, 0x38).use { connection ->
        I2CConnection(bus, 0x39).use { connectionMsb ->
            val sensor = Veml6070Minimal(connection, connectionMsb)                                     // Create VEML6070 driver, (connection, connectionMsb) → Veml6070Minimal
            sensor.init()                                                                               // Start at 1T, ACK off, () → Unit

            while (true) {
                Thread.sleep(200L)                                                                      // at least one refresh time (125 ms at RSET 300 kΩ)
                val steps = sensor.readUva()                                                            // Read UVA, () → Int steps
                println("UVA $steps steps")
            }
        }
    }
}
