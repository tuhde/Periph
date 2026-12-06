///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2
import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.rtc.Ds1371Minimal

fun main(args: Array<String>) {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, Ds1371Minimal.DEFAULT_ADDRESS).use { connection ->      // open I²C bus, fixed device address, (bus, address) → I2CConnection
        val rtc = Ds1371Minimal(connection)                                    // Create DS1371 driver, (connection) → Ds1371Minimal

        repeat(10) {
            val seconds = rtc.getSeconds()                                      // Read 32-bit counter, () → Long s since 1970-01-01 UTC
            val dt = rtc.getDatetime()                                          // Read UTC date/time, () → DateTime
            println("%d  %04d-%02d-%02dT%02d:%02d:%02dZ".format(seconds, dt.year, dt.month, dt.day, dt.hour, dt.minute, dt.second))
            Thread.sleep(1000)
        }
    }
}
