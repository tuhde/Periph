///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.temperature.TMP007Minimal
import it.uhde.periph.chips.temperature.TMP007Full

/** Demo scenario: monitor an object's temperature for 30 s with limit alerts, then power-cycle. */
fun main() {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, TMP007Minimal.DEFAULT_ADDRESS).use { connection ->     // open I²C bus, device address, (bus, address=0x40) → I2CConnection
        val sensor = TMP007Full(connection)                                // construct driver, (connection) → TMP007Full

        // --- Four averages (1.01 s), transient correction on ---
        sensor.setConversionRate(2)                                        // Set conversion rate, (rate) → Unit
        sensor.setTransientCorrection(true)                                // Set transient correction, (enable) → Unit
        println("conversion time %.2f s".format(sensor.conversionTime()))  // Read conversion time, () → Double s

        // --- Object limits 20..40 °C, interrupt mode, object high/low sources only ---
        sensor.setObjectLimits(20.0, 40.0)                                 // Set object limits, (low, high) → Unit
        sensor.setDieLimits(-20.0, 80.0)                                   // Set die limits, (low, high) → Unit
        sensor.setAlertMode(false)                                         // Set alert mode, (comparator) → Unit
        sensor.enableInterrupt(TMP007Full.SOURCE_OBJECT_HIGH or TMP007Full.SOURCE_OBJECT_LOW) // Enable interrupt sources, (source) → Unit

        // --- Monitor for 30 s ---
        repeat(30) {
            while (!sensor.dataReady()) Thread.sleep(50)                   // Read conversion-ready flag, () → Boolean
            if (!sensor.dataValid()) {                                     // Read data validity, () → Boolean
                println("invalid sample")
                return@repeat
            }
            val obj = sensor.objectTemperature()                           // Read object temperature, () → Double °C
            val die = sensor.dieTemperature()                              // Read die temperature, () → Double °C
            val volts = sensor.sensorVoltage()                             // Read thermopile voltage, () → Double V
            val status = sensor.readStatus() or sensor.pollInterrupt()     // Read STATUS, () → Int
            println("object %.3f °C, die %.3f °C, sensor %.3f uV, status 0x%04X".format(obj, die, volts * 1e6, status))
            if (status and TMP007Full.SOURCE_OBJECT_HIGH != 0) println("ALERT: object above limit")
            if (status and TMP007Full.SOURCE_OBJECT_LOW != 0) println("ALERT: object below limit")
        }

        // --- Comparator mode: 35 °C high, 30 °C low (hysteresis) ---
        sensor.setObjectLimits(30.0, 35.0)                                 // Set object limits, (low, high) → Unit
        sensor.setAlertMode(true)                                          // Set alert mode, (comparator) → Unit
        sensor.disableInterrupt(TMP007Full.SOURCE_OBJECT_HIGH or TMP007Full.SOURCE_OBJECT_LOW) // Disable interrupt sources, (source) → Unit
        println("comparator mode")

        // --- Power down, then resume and reset ---
        sensor.powerDown()                                                 // Power down, () → Unit
        Thread.sleep(1000)
        sensor.powerUp()                                                   // Power up, () → Unit
        sensor.reset()                                                     // Reset, () → Unit
    }
}
