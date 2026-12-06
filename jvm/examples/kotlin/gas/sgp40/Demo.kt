///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.gas.Sgp40Full

const val DEDICATED_BUS = false

/** Samples once per second; the Gas Index Algorithm assumes that cadence. */
fun run(sensor: Sgp40Full, seconds: Int, note: String) {
    println("--- $note ---")
    val start = System.currentTimeMillis()
    for (second in 0 until seconds) {
        val r = sensor.read()                                                                       // Measure VOC signal, () → Sgp40Measurement {vocRaw, vocIndex}
        if (second % 5 == 0) println("%3d s  raw %5d  VOC index %3d".format(second, r.vocRaw, r.vocIndex))
        Thread.sleep(maxOf(0L, start + (second + 1) * 1000L - System.currentTimeMillis()))
    }
}

fun main() {
    val bus  = System.getenv().getOrDefault("I2C_BUS", "1").toInt()
    val addr = System.getenv().getOrDefault("I2C_ADDR", "0x59").replaceFirst("^0[xX]", "").toInt(16)

    I2CConnection(bus, addr).use { connection ->
        val sensor = Sgp40Full(connection)                                                          // Create SGP40 driver, (connection) → Sgp40Full
        sensor.init()                                                                               // Read serial number, () → Unit

        // --- Identity and self-test ---
        println("serial %012x".format(sensor.serialNumber()))                                       // Serial number, () → Long
        println("self-test passed: ${sensor.selfTest()}")                                          // Self-test (320 ms), () → Boolean

        // --- VOC index monitor ---
        // The VOC Index stays 0 during the 45 s blackout, then settles around 100 in clean indoor air.
        run(sensor, 90, "default compensation (50 %RH, 25 C)")

        // --- Live compensation ---
        // Feed the values of a humidity sensor (fixed numbers here) for accurate results.
        sensor.setCompensation(40.0, 22.0)                                                          // Store compensation, (humidityRh, temperatureC) → Unit
        println("raw with live compensation: ${sensor.readRaw()}")                                 // Raw signal, () → Int
        println("raw with explicit values: ${sensor.readRaw(60.0, 24.0)}")                         // Raw signal with explicit values, (humidityRh, temperatureC) → Int
        println("index: ${sensor.readVocIndex()}")                                                 // VOC Index, () → Int

        // --- VOC event ---
        // Hold a marker pen or an alcohol wipe near the sensor: the raw signal drops and the VOC Index rises above 100.
        run(sensor, 30, "VOC event: bring a marker pen near the sensor")

        // --- Back to defaults, heater off and on ---
        sensor.clearCompensation()                                                                  // Default compensation, () → Unit
        sensor.heaterOff()                                                                          // Heater off, () → Unit
        Thread.sleep(2000)
        println("after heater off, the next read restarts the hotplate: ${sensor.read()}")        // Measure VOC signal, () → Sgp40Measurement

        // --- Algorithm reset ---
        sensor.resetAlgorithm()                                                                     // Reset the algorithm, () → Unit
        run(sensor, 50, "after resetAlgorithm: the blackout restarts (index 0 for 45 s)")

        // --- Raw command access ---
        println("serial word 0 via readWord: 0x%04x".format(sensor.readWord(0x3682)))              // Raw read, (command) → Int
        sensor.writeCommand(0x3615)                                                                 // Raw write, (command, data) → Unit
        println("heater switched off via writeCommand")

        // --- Soft reset ---
        // The general-call reset reaches every device on the bus that supports
        // the general call, so it is skipped unless the SGP40 has its own bus.
        if (DEDICATED_BUS) {
            I2CConnection(bus, 0x00).use { generalCall ->
                sensor.softReset(generalCall)                                                       // General-call soft reset, (generalCall) → Unit
            }
            println("soft reset done, algorithm cleared")
        } else {
            println("soft reset skipped (shared bus)")
        }
    }
}
