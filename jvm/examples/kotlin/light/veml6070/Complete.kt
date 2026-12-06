///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.light.Veml6070Full

fun main() {
    val bus = System.getenv().getOrDefault("I2C_BUS", "1").toInt()

    I2CConnection(bus, 0x38).use { connection ->
    I2CConnection(bus, 0x39).use { connectionMsb ->
    I2CConnection(bus, 0x18).use { ara ->
        val sensor = Veml6070Full(connection, connectionMsb, ara)                                       // Create VEML6070 driver, (connection, connectionMsb, ara=null) → Veml6070Full
                                                                                                        // ara is only needed by pollInterrupt()
        sensor.init()                                                                                   // Clear ACK, start at 1T, () → Unit
                                                                                                        // reads the ARA, then writes command 0x06

        System.out.printf("refresh time %.3f s%n", sensor.refreshTime(300.0))                           // Refresh time, (rsetKohm=300) → Double s
                                                                                                        // RSET / 2.4 ms x IT factor
        Thread.sleep(200L)
        println("UVA ${sensor.readUva()} steps")                                                        // Read UVA, () → Int steps
                                                                                                        // MSB from 0x39, then LSB from 0x38
        System.out.printf("irradiance %.3f W/m2%n", sensor.readIrradiance(300.0))                       // Read irradiance, (rsetKohm=300) → Double W/m²
                                                                                                        // 0.05 W/m² per step at 100 ms refresh

        sensor.setIntegrationTime(2.0)                                                                  // Set integration time, (factor 0.5|1|2|4) → Unit
        println("integration time ${sensor.getIntegrationTime()} T")                                    // Get integration time, () → Double
                                                                                                        // from the shadow command (no read-back)
        System.out.printf("command 0x%02X%n", sensor.command())                                         // Last command byte, () → Int
                                                                                                        // 0x0A at 2T

        sensor.shutdown()                                                                               // Enter shutdown, () → Unit
                                                                                                        // 1 µA, SD = 1
        sensor.wake()                                                                                   // Leave shutdown, () → Unit
                                                                                                        // wait one refresh time before reading

        sensor.setAck(true, 145)                                                                        // Configure ACK, (enabled, thresholdSteps=102) → Unit
                                                                                                        // threshold 102 or 145 steps
        sensor.setAck(false)

        sensor.onInterrupt({ status -> println("ACK $status") })                                        // Subscribe, (callback, pin=connection.intPin()) → Unit
                                                                                                        // ACK pin edge, or 5 ms ARA polling
        sensor.enableInterrupt(102)                                                                     // Enable ACK, (thresholdSteps=102) → Unit
        println("ARA ${sensor.pollInterrupt()}")                                                        // Read the ARA, () → Int
                                                                                                        // 1 if the sensor was alerting (releases ACK), 0 otherwise
        sensor.disableInterrupt()                                                                       // Disable ACK, () → Unit
        sensor.offInterrupt()                                                                           // Unsubscribe, () → Unit
    }
    }
    }
}
