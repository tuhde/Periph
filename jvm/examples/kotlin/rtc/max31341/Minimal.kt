///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-kotlin:1.6.1
import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.rtc.Max31341Minimal

fun main(args: Array<String>) {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, Max31341Minimal.DEFAULT_ADDRESS).use { connection ->      // open I²C bus, fixed device address, (bus, address) → I2CConnection
        val rtc = Max31341Minimal(connection)                                    // Create MAX31341 driver, (connection) → Max31341Minimal

        repeat(10) {
            val dt = rtc.getDatetime()                                          // Read date/time, () → DateTime
            println("%04d-%02d-%02d %02d:%02d:%02d weekday %d".format(dt.year, dt.month, dt.day, dt.hour, dt.minute, dt.second, dt.weekday))
            Thread.sleep(1000)
        }
    }
}
