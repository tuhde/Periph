///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-groovy:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.rtc.PCF8573Minimal

def bus = System.getenv("I2C_BUS") ? Integer.parseInt(System.getenv("I2C_BUS")) : 1

def connection = new I2CConnection(bus, PCF8573Minimal.DEFAULT_ADDRESS)  // open I²C bus, (bus, address 0x68) → I2CConnection
try {
    def rtc = new PCF8573Minimal(connection)                           // construct driver, no bus access, (connection) → PCF8573Minimal

    10.times {
        def t = rtc.getTime()                                          // Read the clock, () → Time(month, day, hour, minute)
        println(String.format("%02d-%02d %02d:%02d", t.month, t.day, t.hour, t.minute))
        Thread.sleep(1000)
    }
} finally {
    connection.close()
}
