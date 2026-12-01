///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-kotlin:1.6.1

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.gas.Sgp30Full

const val DEDICATED_BUS = false

fun label(tvoc: Int) = when {
    tvoc < 220 -> "good"
    tvoc < 660 -> "moderate"
    tvoc < 2200 -> "poor"
    else -> "unhealthy"
}

fun main() {
    val bus  = System.getenv().getOrDefault("I2C_BUS", "1").toInt()
    val addr = System.getenv().getOrDefault("I2C_ADDR", "0x58").replaceFirst("^0[xX]", "").toInt(16)

    I2CConnection(bus, addr).use { connection ->
        val sensor = Sgp30Full(connection)                                                          // Create SGP30 driver, (connection) → Sgp30Full
        sensor.init()                                                                               // Read serial ID, Init_air_quality, () → Unit

        // --- Identity and self-test ---
        // The serial ID and feature set identify the part. The self-test is a
        // production test that disturbs the air-quality algorithm, so the
        // algorithm is restarted right after it.
        println("serial %012x, feature set 0x%04x".format(sensor.serialId(), sensor.featureSet())) // Serial ID, () → Long / Feature set, () → Int
        println("self-test passed: ${sensor.selfTest()}")                                          // Self-test (220 ms), () → Boolean
        sensor.initAirQuality()                                                                     // Init_air_quality, () → Unit

        // --- Humidity compensation ---
        // The SGP30 wants absolute humidity (g/m³). Without a humidity sensor
        // this demo uses a fixed 50 %RH at 25 °C; with one, feed its values
        // every few seconds.
        val ah = sensor.setHumidityFromRh(50.0, 25.0)                                               // Humidity from RH and T, (humidityRh, temperatureC) → Double g/m³
        println("absolute humidity %.2f g/m3".format(ah))
        sensor.setHumidity(ah)                                                                      // Absolute humidity, (absoluteHumidityGM3) → Unit

        // --- Air-quality monitor ---
        // The algorithm needs one measurement per second. The first 15 s are the
        // initialisation phase and return fixed 400 ppm / 0 ppb.
        val start = System.currentTimeMillis()
        for (second in 0 until 60) {
            val r = sensor.read()                                                                   // Measure air quality, () → Sgp30Measurement {co2eqPpm, tvocPpb}
            if (second % 10 == 0) {
                println("%2d s  CO2eq %5d ppm  TVOC %5d ppb (%s)".format(second, r.co2eqPpm, r.tvocPpb, label(r.tvocPpb)))
            }
            Thread.sleep(maxOf(0L, start + (second + 1) * 1000L - System.currentTimeMillis()))
        }
        println("single values: CO2eq ${sensor.readCo2eq()} ppm, TVOC ${sensor.readTvoc()} ppb")  // CO₂eq, () → Int ppm / TVOC, () → Int ppb

        // --- Baseline persistence ---
        // The baseline holds what the algorithm learned. Save it regularly (the
        // Sensirion driver integration guide recommends hourly once the sensor
        // has run for 12 h) and restore it after Init_air_quality on the next
        // start-up.
        val baseline = sensor.getBaseline()                                                         // Baseline, () → Sgp30Baseline {co2eq, tvoc}
        println("baseline CO2eq 0x%04x, TVOC 0x%04x".format(baseline.co2eq, baseline.tvoc))
        sensor.setBaseline(baseline.co2eq, baseline.tvoc)                                           // Restore baseline, (co2eq, tvoc) → Unit

        // --- Raw signals ---
        // H₂ and ethanol signals for verification: ln(c/c_ref) = (s_ref - s_out) / 512.
        val raw = sensor.readRaw()                                                                  // Raw signals, () → Sgp30RawSignals {h2, ethanol}
        println("raw H2 ${raw.h2}, ethanol ${raw.ethanol}")

        // --- Raw command access ---
        println("feature set via readWord: 0x%04x".format(sensor.readWord(0x202F)))                // Raw read, (command) → Int
        sensor.writeCommand(0x2061, byteArrayOf(0x0B, 0x92.toByte()))                               // Raw write, (command, data) → Unit
        println("humidity reset to the 11.57 g/m3 default")

        // --- Soft reset ---
        // The general-call reset reaches every device on the bus that supports
        // the general call, so it is skipped unless the SGP30 has its own bus.
        if (DEDICATED_BUS) {
            I2CConnection(bus, 0x00).use { generalCall ->
                sensor.softReset(generalCall)                                                       // General-call soft reset, (generalCall) → Unit
            }
            println("soft reset done, algorithm restarted")
        } else {
            println("soft reset skipped (shared bus)")
        }
    }
}
