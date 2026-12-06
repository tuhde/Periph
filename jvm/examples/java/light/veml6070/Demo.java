///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.light.Veml6070Full;

public class Demo {

    static final double RSET_KOHM = 300;                                                                // resistor on the RSET pin of the board

    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, 0x38);
             var connectionMsb = new I2CConnection(bus, 0x39);
             var ara = new I2CConnection(bus, 0x18)) {
            var sensor = new Veml6070Full(connection, connectionMsb, ara);                              // Create VEML6070 driver, (connection, connectionMsb, ara) → Veml6070Full
            sensor.init();                                                                              // Clear ACK, start at 1T, () → void

            // --- UVA monitor ---------------------------------------------
            // Refresh time for the configured RSET
            double period = sensor.refreshTime(RSET_KOHM);                                              // Refresh time, (rsetKohm) → double s
            long periodMs = Math.round(period * 1000);
            System.out.printf("refresh time %d ms at RSET %.0f kOhm%n", periodMs, RSET_KOHM);

            // UVA steps and irradiance every refresh period for 20 s
            long end = System.currentTimeMillis() + 20_000;
            while (System.currentTimeMillis() < end) {
                Thread.sleep(periodMs);
                int steps = sensor.readUva();                                                           // Read UVA, () → int steps
                System.out.printf("%5d steps  %.3f W/m2%n", steps, steps * 0.05 * 100 / (period * 1000));
            }
            Thread.sleep(periodMs);
            System.out.printf("irradiance %.3f W/m2%n", sensor.readIrradiance(RSET_KOHM));              // Read irradiance, (rsetKohm) → double W/m²

            // Step through the integration times: the count scales with the time
            for (double factor : new double[]{0.5, 1, 2, 4}) {
                sensor.setIntegrationTime(factor);                                                      // Set integration time, (factor) → void
                Thread.sleep(Math.round(2000 * sensor.refreshTime(RSET_KOHM)));                         // discard the sample in progress
                System.out.printf("IT %.1fT (cmd 0x%02X): %d steps%n",
                        sensor.getIntegrationTime(), sensor.command(), sensor.readUva());
            }
            sensor.setIntegrationTime(1);

            // Shutdown and wake
            sensor.shutdown();                                                                          // Enter shutdown, () → void
            System.out.printf("shut down, cmd 0x%02X%n", sensor.command());                             // Last command byte, () → int
            Thread.sleep(1000);
            sensor.wake();                                                                              // Leave shutdown, () → void
            Thread.sleep(periodMs);
            System.out.printf("awake: %d steps%n", sensor.readUva());

            // ACK output at 102 steps: hold a UV source near the sensor
            sensor.setAck(true, 145);                                                                   // Configure ACK, (enabled, thresholdSteps) → void
            sensor.enableInterrupt(102);                                                                // Enable ACK, (thresholdSteps=102) → void
            for (int i = 0; i < 20; i++) {                                                              // 10 s of explicit ARA reads
                Thread.sleep(500);
                System.out.printf("%5d steps  ARA %d%n", sensor.readUva(), sensor.pollInterrupt());     // Read the ARA, () → int
            }
            sensor.onInterrupt(status -> System.out.println("  ACK callback " + status));               // Subscribe, (callback) → void
            Thread.sleep(10_000);                                                                       // 10 s of callbacks
            sensor.offInterrupt();                                                                      // Unsubscribe, () → void
            sensor.disableInterrupt();                                                                  // Disable ACK, () → void
        }
    }
}
