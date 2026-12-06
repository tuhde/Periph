///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.gas.Sgp30Minimal

fun main() {
    val bus  = System.getenv().getOrDefault("I2C_BUS", "1").toInt()
    val addr = System.getenv().getOrDefault("I2C_ADDR", "0x58").replaceFirst("^0[xX]", "").toInt(16)

    I2CConnection(bus, addr).use { connection ->
        val sensor = Sgp30Minimal(connection)                                                       // Create SGP30 driver, (connection) → Sgp30Minimal
        sensor.init()                                                                               // Read serial ID, Init_air_quality, () → Unit

        while (true) {
            val r = sensor.read()                                                                   // Measure air quality, () → Sgp30Measurement {co2eqPpm ppm, tvocPpb ppb}
            println("CO2eq ${r.co2eqPpm} ppm  TVOC ${r.tvocPpb} ppb")
            Thread.sleep(1000)
        }
    }
}
