///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-kotlin:1.6.1

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.rtc.PCF8573Minimal

fun main() {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, PCF8573Minimal.DEFAULT_ADDRESS).use { connection ->  // open I²C bus, (bus, address 0x68) → I2CConnection
        val rtc = PCF8573Minimal(connection)                              // construct driver, no bus access, (connection) → PCF8573Minimal

        repeat(10) {
            val t = rtc.getTime()                                         // Read the clock, () → Time(month, day, hour, minute)
            println("%02d-%02d %02d:%02d".format(t.month, t.day, t.hour, t.minute))
            Thread.sleep(1000)
        }
    }
}
