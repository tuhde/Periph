///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-groovy:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.gas.Scd30Minimal

def bus  = System.getenv().getOrDefault("I2C_BUS", "1") as int
def addr = Integer.parseInt(System.getenv().getOrDefault("I2C_ADDR", "0x61").replaceFirst("^0[xX]", ""), 16)

def connection = new I2CConnection(bus, addr)
try {
    def sensor = new Scd30Minimal(connection)                                                       // Create SCD30 driver, (connection) → Scd30Minimal
    sensor.init()                                                                                   // Read firmware/interval, start measuring, () → void

    while (true) {
        def r = sensor.read()                                                                       // Wait for the next sample, () → Measurement {co2Ppm ppm, temperatureC °C, humidityRh %RH}
        System.out.printf("CO2 %.0f ppm  %.2f C  %.1f %%RH%n", r.co2Ppm(), r.temperatureC(), r.humidityRh())
    }
} finally {
    connection.close()
}
