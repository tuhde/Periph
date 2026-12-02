///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-groovy:1.6.1

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.gas.Sgp40Minimal

def bus  = System.getenv().getOrDefault("I2C_BUS", "1") as int
def addr = Integer.parseInt(System.getenv().getOrDefault("I2C_ADDR", "0x59").replaceFirst("^0[xX]", ""), 16)

def connection = new I2CConnection(bus, addr)
try {
    def sensor = new Sgp40Minimal(connection)                                                       // Create SGP40 driver, (connection) → Sgp40Minimal
    sensor.init()                                                                                   // Read serial number, () → void

    while (true) {
        def r = sensor.read()                                                                       // Measure VOC signal, () → Measurement {vocRaw ticks, vocIndex}
        System.out.printf("raw %d  VOC index %d%n", r.vocRaw(), r.vocIndex())
        Thread.sleep(1000)
    }
} finally {
    connection.close()
}
