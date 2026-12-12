///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-kotlin:1.7.0

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.gas.Sps30Minimal

fun main() {
    val bus  = System.getenv().getOrDefault("I2C_BUS", "1").toInt()
    val addr = System.getenv().getOrDefault("I2C_ADDR", "0x69").replaceFirst("^0[xX]", "").toInt(16)

    I2CConnection(bus, addr).use { connection ->
        val sensor = Sps30Minimal(connection)                                                       // Create SPS30 driver, (connection) → Sps30Minimal
        sensor.init()                                                                               // Read article code, start measurement, () → Unit

        while (true) {
            val m = sensor.read()                                                                   // Wait for next sample, () → Sps30Mass {pm1_0, pm2_5, pm4_0, pm10} µg/m³
            println("PM1.0 %.1f  PM2.5 %.1f  PM4.0 %.1f  PM10 %.1f ug/m3".format(m.pm1_0, m.pm2_5, m.pm4_0, m.pm10))
        }
    }
}
