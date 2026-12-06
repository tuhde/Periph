///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.gyroscope.ITG3200Minimal

fun main() {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, ITG3200Minimal.DEFAULT_ADDRESS).use { connection -> // open I²C bus, device address, (bus, address=0x68) → I2CConnection
        val s = ITG3200Minimal(connection) // construct driver, writes the defaults, (connection) → ITG3200Minimal

        repeat(50) {                                                                                         // Read angular rates, () → double[] {x, y, z} °/s
            val r = s.readGyro()
            println("x=%.2f y=%.2f z=%.2f °/s".format(r[0], r[1], r[2]))
            Thread.sleep(100)
        }
    }
}
