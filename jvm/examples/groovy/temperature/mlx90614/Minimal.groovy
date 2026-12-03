///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-groovy:1.6.1

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.temperature.MLX90614Minimal

def bus = System.getenv("I2C_BUS") ? Integer.parseInt(System.getenv("I2C_BUS")) : 1

def connection = new I2CConnection(bus, MLX90614Minimal.DEFAULT_ADDRESS)                              // open I²C bus, device address, (bus, address=0x5A) → I2CConnection
try {
    def sensor = new MLX90614Minimal(connection)                                                      // construct driver (no bus access), (connection, address=0x5A) → MLX90614Minimal

    10.times {
        def t = sensor.readObjectTemperature()                                                        // Read object temperature, () → double °C
        printf("%.2f °C%n", t)
        Thread.sleep(1000)
    }
} finally {
    connection.close()
}
