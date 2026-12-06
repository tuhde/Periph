///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-groovy:1.6.2
import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.rtc.Ds1371Minimal

def bus = System.getenv("I2C_BUS") ? Integer.parseInt(System.getenv("I2C_BUS")) : 1

def connection = new I2CConnection(bus, Ds1371Minimal.DEFAULT_ADDRESS)         // open I²C bus, fixed device address, (bus, address) → I2CConnection
try {
    def rtc = new Ds1371Minimal(connection)                                    // Create DS1371 driver, (connection) → Ds1371Minimal

    10.times {
        long seconds = rtc.getSeconds()                                         // Read 32-bit counter, () → long s since 1970-01-01 UTC
        def dt = rtc.getDatetime()                                              // Read UTC date/time, () → DateTime
        println(String.format("%d  %04d-%02d-%02dT%02d:%02d:%02dZ", seconds,
                dt.year, dt.month, dt.day, dt.hour, dt.minute, dt.second))
        Thread.sleep(1000)
    }
} finally {
    connection.close()
}
