///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.light.Veml6070Full

const val RSET_KOHM = 300.0                                                                             // resistor on the RSET pin of the board

fun main() {
    val bus = System.getenv().getOrDefault("I2C_BUS", "1").toInt()

    I2CConnection(bus, 0x38).use { connection ->
    I2CConnection(bus, 0x39).use { connectionMsb ->
    I2CConnection(bus, 0x18).use { ara ->
        val sensor = Veml6070Full(connection, connectionMsb, ara)                                       // Create VEML6070 driver, (connection, connectionMsb, ara) → Veml6070Full
        sensor.init()                                                                                   // Clear ACK, start at 1T, () → Unit

        // --- UVA monitor -------------------------------------------------
        // Refresh time for the configured RSET
        val period = sensor.refreshTime(RSET_KOHM)                                                      // Refresh time, (rsetKohm) → Double s
        val periodMs = Math.round(period * 1000)
        System.out.printf("refresh time %d ms at RSET %.0f kOhm%n", periodMs, RSET_KOHM)

        // UVA steps and irradiance every refresh period for 20 s
        val end = System.currentTimeMillis() + 20_000
        while (System.currentTimeMillis() < end) {
            Thread.sleep(periodMs)
            val steps = sensor.readUva()                                                                // Read UVA, () → Int steps
            System.out.printf("%5d steps  %.3f W/m2%n", steps, steps * 0.05 * 100 / (period * 1000))
        }
        Thread.sleep(periodMs)
        System.out.printf("irradiance %.3f W/m2%n", sensor.readIrradiance(RSET_KOHM))                   // Read irradiance, (rsetKohm) → Double W/m²

        // Step through the integration times: the count scales with the time
        for (factor in doubleArrayOf(0.5, 1.0, 2.0, 4.0)) {
            sensor.setIntegrationTime(factor)                                                           // Set integration time, (factor) → Unit
            Thread.sleep(Math.round(2000 * sensor.refreshTime(RSET_KOHM)))                              // discard the sample in progress
            System.out.printf("IT %.1fT (cmd 0x%02X): %d steps%n", sensor.getIntegrationTime(), sensor.command(), sensor.readUva())
        }
        sensor.setIntegrationTime(1.0)

        // Shutdown and wake
        sensor.shutdown()                                                                               // Enter shutdown, () → Unit
        System.out.printf("shut down, cmd 0x%02X%n", sensor.command())                                  // Last command byte, () → Int
        Thread.sleep(1000L)
        sensor.wake()                                                                                   // Leave shutdown, () → Unit
        Thread.sleep(periodMs)
        println("awake: ${sensor.readUva()} steps")

        // ACK output at 102 steps: hold a UV source near the sensor
        sensor.setAck(true, 145)                                                                        // Configure ACK, (enabled, thresholdSteps) → Unit
        sensor.enableInterrupt(102)                                                                     // Enable ACK, (thresholdSteps=102) → Unit
        repeat(20) {                                                                                    // 10 s of explicit ARA reads
            Thread.sleep(500L)
            System.out.printf("%5d steps  ARA %d%n", sensor.readUva(), sensor.pollInterrupt())          // Read the ARA, () → Int
        }
        sensor.onInterrupt({ status -> println("  ACK callback $status") })                             // Subscribe, (callback) → Unit
        Thread.sleep(10_000L)                                                                           // 10 s of callbacks
        sensor.offInterrupt()                                                                           // Unsubscribe, () → Unit
        sensor.disableInterrupt()                                                                       // Disable ACK, () → Unit
    }
    }
    }
}
