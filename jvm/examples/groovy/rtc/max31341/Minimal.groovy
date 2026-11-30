///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-groovy:1.6.1
import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.rtc.Max31341Minimal

def bus = System.getenv("I2C_BUS") ? Integer.parseInt(System.getenv("I2C_BUS")) : 1

def connection = new I2CConnection(bus, Max31341Minimal.DEFAULT_ADDRESS)         // open I²C bus, fixed device address, (bus, address) → I2CConnection
try {
    def rtc = new Max31341Minimal(connection)                                    // Create MAX31341 driver, (connection) → Max31341Minimal

    10.times {
        def dt = rtc.getDatetime()                                              // Read date/time, () → DateTime
        println(String.format("%04d-%02d-%02d %02d:%02d:%02d weekday %d",
                dt.year, dt.month, dt.day, dt.hour, dt.minute, dt.second, dt.weekday))
        Thread.sleep(1000)
    }
} finally {
    connection.close()
}
