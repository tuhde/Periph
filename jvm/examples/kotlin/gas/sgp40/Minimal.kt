///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-kotlin:1.6.1

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.gas.Sgp40Minimal

fun main() {
    val bus  = System.getenv().getOrDefault("I2C_BUS", "1").toInt()
    val addr = System.getenv().getOrDefault("I2C_ADDR", "0x59").replaceFirst("^0[xX]", "").toInt(16)

    I2CConnection(bus, addr).use { connection ->
        val sensor = Sgp40Minimal(connection)                                                       // Create SGP40 driver, (connection) → Sgp40Minimal
        sensor.init()                                                                               // Read serial number, () → Unit

        while (true) {
            val r = sensor.read()                                                                   // Measure VOC signal, () → Sgp40Measurement {vocRaw ticks, vocIndex}
            println("raw ${r.vocRaw}  VOC index ${r.vocIndex}")
            Thread.sleep(1000)
        }
    }
}
