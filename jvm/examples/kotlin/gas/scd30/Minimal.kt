///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.0
//DEPS it.uhde:periph-kotlin:1.6.0

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.gas.Scd30Minimal

fun main() {
    val bus  = System.getenv().getOrDefault("I2C_BUS", "1").toInt()
    val addr = System.getenv().getOrDefault("I2C_ADDR", "0x61").replaceFirst("^0[xX]", "").toInt(16)

    I2CConnection(bus, addr).use { connection ->
        val sensor = Scd30Minimal(connection)                                                       // Create SCD30 driver, (connection) → Scd30Minimal
        sensor.init()                                                                               // Read firmware/interval, start measuring, () → Unit

        while (true) {
            val r = sensor.read()                                                                   // Wait for the next sample, () → Scd30Measurement {co2Ppm ppm, temperatureC °C, humidityRh %RH}
            System.out.printf("CO2 %.0f ppm  %.2f C  %.1f %%RH%n", r.co2Ppm, r.temperatureC, r.humidityRh)
        }
    }
}
