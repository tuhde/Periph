///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-groovy:1.7.0

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.temperature.STDS75Minimal

def bus = System.getenv("I2C_BUS") ? Integer.parseInt(System.getenv("I2C_BUS")) : 1

def connection = new I2CConnection(bus, STDS75Minimal.DEFAULT_ADDRESS)                                 // open I²C bus, device address, (bus, address=0x48) → I2CConnection
try {
    def sensor = new STDS75Minimal(connection)                                                         // construct driver (no bus access), (connection) → STDS75Minimal

    10.times {
        def t = sensor.readTemperature()                                                              // Read temperature, () → double °C
        printf("%.3f °C%n", t)
        Thread.sleep(1000)
    }
} finally {
    connection.close()
}
