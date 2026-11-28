///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.0
//DEPS it.uhde:periph-groovy:1.6.0

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.rtc.BQ32000Minimal

def bus = System.getenv("I2C_BUS") ? Integer.parseInt(System.getenv("I2C_BUS")) : 1

def connection = new I2CConnection(bus, BQ32000Minimal.DEFAULT_ADDRESS)         // open I²C bus, fixed device address, (bus, address) → I2CConnection
try {
    def rtc = new BQ32000Minimal(connection)                                    // Create BQ32000 driver, (connection) → BQ32000Minimal

    10.times {
        def dt = rtc.getDatetime()                                              // Read calendar clock, () → DateTime
        println(String.format("%04d-%02d-%02d %02d:%02d:%02d",
                dt.year, dt.month, dt.day, dt.hour, dt.minute, dt.second))
        Thread.sleep(1000)
    }
} finally {
    connection.close()
}
