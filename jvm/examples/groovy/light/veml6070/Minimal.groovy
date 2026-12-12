///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-groovy:1.7.0

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.light.Veml6070Minimal

def bus = System.getenv().getOrDefault("I2C_BUS", "1") as int

def connection = new I2CConnection(bus, 0x38)
def connectionMsb = new I2CConnection(bus, 0x39)
try {
    def sensor = new Veml6070Minimal(connection, connectionMsb)                                         // Create VEML6070 driver, (connection, connectionMsb) → Veml6070Minimal
    sensor.init()                                                                                       // Start at 1T, ACK off, () → void

    while (true) {
        Thread.sleep(200)                                                                               // at least one refresh time (125 ms at RSET 300 kΩ)
        def steps = sensor.readUva()                                                                    // Read UVA, () → int steps
        println "UVA ${steps} steps"
    }
} finally {
    connection.close()
    connectionMsb.close()
}
