///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-groovy:1.6.1

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.light.Veml6070Full

final double RSET_KOHM = 300.0d                                                                         // resistor on the RSET pin of the board
def bus = System.getenv().getOrDefault("I2C_BUS", "1") as int

def connection = new I2CConnection(bus, 0x38)
def connectionMsb = new I2CConnection(bus, 0x39)
def ara = new I2CConnection(bus, 0x18)
try {
    def sensor = new Veml6070Full(connection, connectionMsb, ara)                                       // Create VEML6070 driver, (connection, connectionMsb, ara) → Veml6070Full
    sensor.init()                                                                                       // Clear ACK, start at 1T, () → void

    // --- UVA monitor -----------------------------------------------------
    // Refresh time for the configured RSET
    double period = sensor.refreshTime(RSET_KOHM)                                                       // Refresh time, (rsetKohm) → double s
    long periodMs = Math.round(period * 1000)
    System.out.printf("refresh time %d ms at RSET %.0f kOhm%n", periodMs, RSET_KOHM)

    // UVA steps and irradiance every refresh period for 20 s
    long end = System.currentTimeMillis() + 20_000
    while (System.currentTimeMillis() < end) {
        Thread.sleep(periodMs)
        int steps = sensor.readUva()                                                                    // Read UVA, () → int steps
        System.out.printf("%5d steps  %.3f W/m2%n", steps, steps * 0.05d * 100 / (period * 1000))
    }
    Thread.sleep(periodMs)
    System.out.printf("irradiance %.3f W/m2%n", sensor.readIrradiance(RSET_KOHM))                       // Read irradiance, (rsetKohm) → double W/m²

    // Step through the integration times: the count scales with the time
    for (double factor : [0.5d, 1.0d, 2.0d, 4.0d]) {
        sensor.setIntegrationTime(factor)                                                               // Set integration time, (factor) → void
        Thread.sleep(Math.round(2000 * sensor.refreshTime(RSET_KOHM)))                                  // discard the sample in progress
        System.out.printf("IT %.1fT (cmd 0x%02X): %d steps%n", sensor.getIntegrationTime(), sensor.command(), sensor.readUva())
    }
    sensor.setIntegrationTime(1.0d)

    // Shutdown and wake
    sensor.shutdown()                                                                                   // Enter shutdown, () → void
    System.out.printf("shut down, cmd 0x%02X%n", sensor.command())                                      // Last command byte, () → int
    Thread.sleep(1000)
    sensor.wake()                                                                                       // Leave shutdown, () → void
    Thread.sleep(periodMs)
    println "awake: ${sensor.readUva()} steps"

    // ACK output at 102 steps: hold a UV source near the sensor
    sensor.setAck(true, 145)                                                                            // Configure ACK, (enabled, thresholdSteps) → void
    sensor.enableInterrupt(102)                                                                         // Enable ACK, (thresholdSteps=102) → void
    20.times {                                                                                          // 10 s of explicit ARA reads
        Thread.sleep(500)
        System.out.printf("%5d steps  ARA %d%n", sensor.readUva(), sensor.pollInterrupt())              // Read the ARA, () → int
    }
    sensor.onInterrupt({ int status -> println "  ACK callback ${status}" } as java.util.function.IntConsumer)  // Subscribe, (callback) → void
    Thread.sleep(10_000)                                                                                // 10 s of callbacks
    sensor.offInterrupt()                                                                               // Unsubscribe, () → void
    sensor.disableInterrupt()                                                                           // Disable ACK, () → void
} finally {
    connection.close()
    connectionMsb.close()
    ara.close()
}
