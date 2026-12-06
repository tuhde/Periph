///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.gas.Scd41Minimal

fun main() {
    val bus  = System.getenv().getOrDefault("I2C_BUS", "1").toInt()
    val addr = System.getenv().getOrDefault("I2C_ADDR", "0x62").replaceFirst("^0[xX]", "").toInt(16)

    I2CConnection(bus, addr).use { connection ->
        val sensor = Scd41Minimal(connection)                                                       // Create SCD41 driver, (connection) → Scd41Minimal
        sensor.init()                                                                               // Stop, read serial, start periodic, () → Unit

        while (true) {
            val r = sensor.read()                                                                   // Wait for the next sample, () → Scd41Measurement {co2Ppm ppm, temperatureC °C, humidityRh %RH}
            System.out.printf("CO2 %.0f ppm  %.2f C  %.1f %%RH%n", r.co2Ppm, r.temperatureC, r.humidityRh)
        }
    }
}
