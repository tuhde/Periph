///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-kotlin:1.6.1
import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.rtc.MCP7940NMinimal

fun main(args: Array<String>) {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, MCP7940NMinimal.DEFAULT_ADDRESS).use { connection ->      // open I²C bus, fixed device address, (bus, address) → I2CConnection
        val rtc = MCP7940NMinimal(connection)                                    // Create MCP7940N driver, (connection) → MCP7940NMinimal
        rtc.setDatetime(2027, 1, 1, 5, 12, 0, 0)                                 // Write date/time and start the oscillator, (year, month, day, weekday, hour, minute, second) → Unit

        repeat(10) {
            val dt = rtc.getDatetime()                                          // Read date/time, () → DateTime
            println("%04d-%02d-%02d %02d:%02d:%02d weekday %d".format(dt.year, dt.month, dt.day, dt.hour, dt.minute, dt.second, dt.weekday))
            Thread.sleep(1000)
        }
    }
}
