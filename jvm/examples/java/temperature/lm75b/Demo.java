///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-java:1.6.1

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.temperature.LM75BFull;

/**
 * Thermal watchdog: Tos 30 °C, Thyst 28 °C, fault queue 2 and the OS output in interrupt mode; prints the temperature and the OS state once per second while the sensor is warmed with a finger. Then shows shutdown/wake and restores the defaults (Tos 80 °C, Thyst 75 °C).
 */
public class Demo {
    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, LM75BFull.DEFAULT_ADDRESS)) {                    // open I²C bus, device address, (bus, address=0x48) → I2CConnection
            var sensor = new LM75BFull(connection);                                                   // construct driver, reads Conf once, (connection) → LM75BFull

            // --- Thermal watchdog: Tos 30 °C, Thyst 28 °C, fault queue 2, interrupt mode ---
            sensor.setTos(30.0);                                                                      // Set Tos, (celsius) → void
            sensor.setThyst(28.0);                                                                    // Set Thyst, (celsius) → void
            sensor.setFaultQueue(2);                                                                  // Set fault queue, (count) → void
            sensor.setOsMode(true);                                                                   // Set OS mode, (interrupt) → void
            System.out.printf("Tos %.1f °C, Thyst %.1f °C%n", sensor.getTos(), sensor.getThyst());    // Read Tos, () → double °C; Read Thyst, () → double °C
            System.out.printf("warm the sensor with a finger ...%n");
            for (int i = 0; i < 30; i++) {
                var t = sensor.readTemperature();                                                     // Read temperature, () → double °C
                var os = sensor.pollInterrupt();                                                      // Poll the OS model, () → boolean
                System.out.printf("%.3f °C  OS %s%n", t, os ? "ACTIVE" : "inactive");
                Thread.sleep(1000);
            }

            // --- Shutdown and wake ---
            sensor.shutdown();                                                                        // Shut down, () → void
            System.out.printf("shutdown %b%n", sensor.isShutdown());                                  // Read shutdown state, () → boolean
            Thread.sleep(2000);
            System.out.printf("frozen %.3f °C%n", sensor.readTemperature());                          // Read temperature, () → double °C
            sensor.wake();                                                                            // Wake, () → void
            Thread.sleep(100);
            System.out.printf("awake %.3f °C%n", sensor.readTemperature());                           // Read temperature, () → double °C

            // --- Restore the power-on defaults ---
            sensor.writeConfig(0x00);                                                                 // Write Conf, (value) → void
            sensor.setTos(80.0);                                                                      // Set Tos, (celsius) → void
            sensor.setThyst(75.0);                                                                    // Set Thyst, (celsius) → void
        }
    }
}
