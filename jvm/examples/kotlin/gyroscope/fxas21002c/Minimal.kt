///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.0-SNAPSHOT
//DEPS it.uhde:periph-kotlin:1.0-SNAPSHOT

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.gyroscope.FXAS21002CMinimal

fun main() {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1
    I2CConnection(bus, 0x20).use { conn ->
        val gyro = FXAS21002CMinimal(conn)                         // Create FXAS21002C driver, (connection)
        repeat(10) {
            val w = gyro.gyro()                                    // Read angular rate, () → [x, y, z] rad/s
            println("x=%.3f y=%.3f z=%.3f rad/s".format(w[0], w[1], w[2]))
            Thread.sleep(100)
        }
    }
}
