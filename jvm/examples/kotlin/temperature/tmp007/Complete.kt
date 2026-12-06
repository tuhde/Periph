///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.temperature.TMP007Minimal
import it.uhde.periph.chips.temperature.TMP007Full

/** Exercises every method in the TMP007 public API; the power-on defaults are restored at the end. */
fun main() {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, TMP007Minimal.DEFAULT_ADDRESS).use { connection ->     // open I²C bus, device address, (bus, address=0x40) → I2CConnection
        val sensor = TMP007Full(connection)                                // construct driver, checks DEVICE_ID, (connection) → TMP007Full

        println("device id 0x%04X".format(sensor.deviceId()))              // Read device ID, () → Int
        println("object %.3f °C".format(sensor.objectTemperature()))       // Read object temperature, () → Double °C
                                                                           // waits for the first conversion; TOBJ >> 2 x 0.03125
        println("die %.3f °C".format(sensor.dieTemperature()))             // Read die temperature, () → Double °C
        println("raw ${sensor.objectTemperatureRaw()} ${sensor.dieTemperatureRaw()}") // Read raw object / die count, () → Int
                                                                           // signed 14-bit counts, 0.03125 °C per LSB
        println("voltage %.3f uV".format(sensor.sensorVoltage() * 1e6))    // Read thermopile voltage, () → Double V
                                                                           // 156.25 nV per LSB
        println("valid ${sensor.dataValid()}")                             // Read data validity, () → Boolean
                                                                           // TOBJ bit 0 (nDV) = 0
        println("ready ${sensor.dataReady()}")                             // Read conversion-ready flag, () → Boolean
                                                                           // CRTF, cleared by the read
        println("status 0x%04X".format(sensor.readStatus()))               // Read STATUS, () → Int
                                                                           // clears latched interrupt-mode flags

        sensor.setConversionRate(1)                                        // Set conversion rate, (rate) → Unit
                                                                           // 0..7; 1 = 2 averages, 0.51 s; restarts the conversion
        println("conversion time %.2f s".format(sensor.conversionTime()))  // Read conversion time, () → Double s
        sensor.setTransientCorrection(true)                                // Set transient correction, (enable) → Unit
                                                                           // TC bit, enables the output filter

        sensor.setObjectLimits(20.0, 40.0)                                 // Set object limits, (low, high) → Unit
                                                                           // 0.5 °C resolution, -256..+255.5 °C
        sensor.setDieLimits(0.0, 60.0)                                     // Set die limits, (low, high) → Unit
        val ol = sensor.getObjectLimits()                                  // Read object limits, () → DoubleArray{low, high} °C
        val dl = sensor.getDieLimits()                                     // Read die limits, () → DoubleArray{low, high} °C
        println("object limits %.1f..%.1f, die limits %.1f..%.1f".format(ol[0], ol[1], dl[0], dl[1]))
        sensor.setAlertMode(false)                                         // Set alert mode, (comparator) → Unit
                                                                           // false = interrupt mode (flags latch until STATUS is read)

        val co = sensor.getCoefficients()                                  // Read coefficients, () → Map<String, Double>
                                                                           // S0, A1, A2, B0, B1, B2, C2, TC0, TC1
        println("A1 ${co["A1"]}")
        sensor.setCoefficients(co)                                         // Write coefficients, (Map<String, Double>) → Unit
                                                                           // volatile registers only, the store command is not supported

        sensor.enableInterrupt(TMP007Full.SOURCE_CONVERSION_READY)         // Enable interrupt source, (source) → Unit
                                                                           // sets the source bit in STATUS_MASK and ALRTEN
        sensor.onInterrupt({ status -> println("ALERT status 0x%04X".format(status)) }) // Subscribe, (callback[, intPin]) → Unit; falling edge, polls without an ALERT pin
        Thread.sleep(3000)
        println("poll 0x%04X".format(sensor.pollInterrupt()))              // Poll STATUS, () → Int
        sensor.offInterrupt()                                              // Unsubscribe, () → Unit
        sensor.disableInterrupt(TMP007Full.SOURCE_CONVERSION_READY)        // Disable interrupt source, (source) → Unit

        sensor.powerDown()                                                 // Power down, () → Unit
                                                                           // MOD = 0, registers keep their values
        sensor.powerUp()                                                   // Power up, () → Unit
                                                                           // MOD = 1, first result after one conversion time
        sensor.reset()                                                     // Reset, () → Unit
                                                                           // RST bit, restores the power-on registers, re-checks DEVICE_ID
    }
}
