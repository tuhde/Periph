///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.light.Veml6070Full;

public class Complete {

    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, 0x38);
             var connectionMsb = new I2CConnection(bus, 0x39);
             var ara = new I2CConnection(bus, 0x18)) {
            var sensor = new Veml6070Full(connection, connectionMsb, ara);                              // Create VEML6070 driver, (connection, connectionMsb, ara=null) → Veml6070Full
                                                                                                        // ara is only needed by pollInterrupt()
            sensor.init();                                                                              // Clear ACK, start at 1T, () → void
                                                                                                        // reads the ARA, then writes command 0x06

            System.out.printf("refresh time %.3f s%n", sensor.refreshTime(300));                        // Refresh time, (rsetKohm) → double s
                                                                                                        // RSET / 2.4 ms x IT factor
            Thread.sleep(200);
            System.out.printf("UVA %d steps%n", sensor.readUva());                                      // Read UVA, () → int steps
                                                                                                        // MSB from 0x39, then LSB from 0x38
            System.out.printf("irradiance %.3f W/m2%n", sensor.readIrradiance(300));                    // Read irradiance, (rsetKohm) → double W/m²
                                                                                                        // 0.05 W/m² per step at 100 ms refresh

            sensor.setIntegrationTime(2);                                                               // Set integration time, (factor 0.5|1|2|4) → void
            System.out.printf("integration time %.1f T%n", sensor.getIntegrationTime());                // Get integration time, () → double
                                                                                                        // from the shadow command (no read-back)
            System.out.printf("command 0x%02X%n", sensor.command());                                    // Last command byte, () → int
                                                                                                        // 0x0A at 2T

            sensor.shutdown();                                                                          // Enter shutdown, () → void
                                                                                                        // 1 µA, SD = 1
            sensor.wake();                                                                              // Leave shutdown, () → void
                                                                                                        // wait one refresh time before reading

            sensor.setAck(true, 145);                                                                   // Configure ACK, (enabled, thresholdSteps=102) → void
                                                                                                        // threshold 102 or 145 steps
            sensor.setAck(false);

            sensor.onInterrupt(status -> System.out.println("ACK " + status));                          // Subscribe, (callback, intPin=connection.intPin()) → void
                                                                                                        // ACK pin edge, or 5 ms ARA polling
            sensor.enableInterrupt(102);                                                                // Enable ACK, (thresholdSteps=102) → void
            System.out.println("ARA " + sensor.pollInterrupt());                                        // Read the ARA, () → int
                                                                                                        // 1 if the sensor was alerting (releases ACK), 0 otherwise
            sensor.disableInterrupt();                                                                  // Disable ACK, () → void
            sensor.offInterrupt();                                                                      // Unsubscribe, () → void
        }
    }
}
