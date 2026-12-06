///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-groovy:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.gas.Sgp30Minimal

def bus  = System.getenv().getOrDefault("I2C_BUS", "1") as int
def addr = Integer.parseInt(System.getenv().getOrDefault("I2C_ADDR", "0x58").replaceFirst("^0[xX]", ""), 16)

def connection = new I2CConnection(bus, addr)
try {
    def sensor = new Sgp30Minimal(connection)                                                       // Create SGP30 driver, (connection) → Sgp30Minimal
    sensor.init()                                                                                   // Read serial ID, Init_air_quality, () → void

    while (true) {
        def r = sensor.read()                                                                       // Measure air quality, () → Measurement {co2eqPpm ppm, tvocPpb ppb}
        System.out.printf("CO2eq %d ppm  TVOC %d ppb%n", r.co2eqPpm(), r.tvocPpb())
        Thread.sleep(1000)
    }
} finally {
    connection.close()
}
