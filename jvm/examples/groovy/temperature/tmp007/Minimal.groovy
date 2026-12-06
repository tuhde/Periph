///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-groovy:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.temperature.TMP007Minimal

def bus = System.getenv("I2C_BUS") ? Integer.parseInt(System.getenv("I2C_BUS")) : 1

def connection = new I2CConnection(bus, TMP007Minimal.DEFAULT_ADDRESS)  // open I²C bus, device address, (bus, address=0x40) → I2CConnection
try {
    def sensor = new TMP007Minimal(connection)                          // construct driver, checks DEVICE_ID == 0x0078, (connection) → TMP007Minimal

    10.times {
        def obj = sensor.objectTemperature()                            // Read object temperature, () → double °C
        def die = sensor.dieTemperature()                               // Read die temperature, () → double °C
        printf("object %.3f °C, die %.3f °C%n", obj, die)
        Thread.sleep(1000)
    }
} finally {
    connection.close()
}
