///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-groovy:1.6.1

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.temperature.LM75BMinimal

def bus = System.getenv("I2C_BUS") ? Integer.parseInt(System.getenv("I2C_BUS")) : 1

def connection = new I2CConnection(bus, LM75BMinimal.DEFAULT_ADDRESS)                                 // open I²C bus, device address, (bus, address=0x48) → I2CConnection
try {
    def sensor = new LM75BMinimal(connection)                                                         // construct driver (no bus access), (connection) → LM75BMinimal

    10.times {
        def t = sensor.readTemperature()                                                              // Read temperature, () → double °C
        printf("%.3f °C%n", t)
        Thread.sleep(1000)
    }
} finally {
    connection.close()
}
