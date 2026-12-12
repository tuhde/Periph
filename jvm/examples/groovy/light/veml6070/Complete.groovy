///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-groovy:1.7.0

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.light.Veml6070Full

def bus = System.getenv().getOrDefault("I2C_BUS", "1") as int

def connection = new I2CConnection(bus, 0x38)
def connectionMsb = new I2CConnection(bus, 0x39)
def ara = new I2CConnection(bus, 0x18)
try {
    def sensor = new Veml6070Full(connection, connectionMsb, ara)                                       // Create VEML6070 driver, (connection, connectionMsb, ara=null) → Veml6070Full
                                                                                                        // ara is only needed by pollInterrupt()
    sensor.init()                                                                                       // Clear ACK, start at 1T, () → void
                                                                                                        // reads the ARA, then writes command 0x06

    System.out.printf("refresh time %.3f s%n", sensor.refreshTime(300.0d))                              // Refresh time, (rsetKohm=300) → double s
                                                                                                        // RSET / 2.4 ms x IT factor
    Thread.sleep(200)
    println "UVA ${sensor.readUva()} steps"                                                             // Read UVA, () → int steps
                                                                                                        // MSB from 0x39, then LSB from 0x38
    System.out.printf("irradiance %.3f W/m2%n", sensor.readIrradiance(300.0d))                          // Read irradiance, (rsetKohm=300) → double W/m²
                                                                                                        // 0.05 W/m² per step at 100 ms refresh

    sensor.setIntegrationTime(2.0d)                                                                     // Set integration time, (factor 0.5|1|2|4) → void
    println "integration time ${sensor.getIntegrationTime()} T"                                         // Get integration time, () → double
                                                                                                        // from the shadow command (no read-back)
    System.out.printf("command 0x%02X%n", sensor.command())                                             // Last command byte, () → int
                                                                                                        // 0x0A at 2T

    sensor.shutdown()                                                                                   // Enter shutdown, () → void
                                                                                                        // 1 µA, SD = 1
    sensor.wake()                                                                                       // Leave shutdown, () → void
                                                                                                        // wait one refresh time before reading

    sensor.setAck(true, 145)                                                                            // Configure ACK, (enabled, thresholdSteps=102) → void
                                                                                                        // threshold 102 or 145 steps
    sensor.setAck(false)

    sensor.onInterrupt({ int status -> println "ACK ${status}" } as java.util.function.IntConsumer)     // Subscribe, (callback, pin=connection.intPin()) → void
                                                                                                        // ACK pin edge, or 5 ms ARA polling
    sensor.enableInterrupt(102)                                                                         // Enable ACK, (thresholdSteps=102) → void
    println "ARA ${sensor.pollInterrupt()}"                                                             // Read the ARA, () → int
                                                                                                        // 1 if the sensor was alerting (releases ACK), 0 otherwise
    sensor.disableInterrupt()                                                                           // Disable ACK, () → void
    sensor.offInterrupt()                                                                               // Unsubscribe, () → void
} finally {
    connection.close()
    connectionMsb.close()
    ara.close()
}
