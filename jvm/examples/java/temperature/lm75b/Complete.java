///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.temperature.LM75BFull;

/**
 * Exercises every method in the LM75B public API; the power-on defaults are restored at the end.
 */
public class Complete {
    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, LM75BFull.DEFAULT_ADDRESS)) {                    // open I²C bus, device address, (bus, address=0x48) → I2CConnection
            var sensor = new LM75BFull(connection);                                                   // construct driver, reads Conf once, (connection) → LM75BFull

            var t = sensor.readTemperature();                                                         // Read temperature, () → double °C
                                                                                                      // decodes Temp, 11 bits, 0.125 °C two's complement
            System.out.printf("temperature %.3f °C%n", t);
            System.out.printf("raw %d%n", sensor.readRaw());                                          // Read raw count, () → int
                                                                                                      // signed 11-bit count, 0.125 °C per LSB
            System.out.printf("config 0x%02X%n", sensor.readConfig());                                // Read Conf, () → int
                                                                                                      // reset value 0x00; refreshes the shadow copy
            sensor.writeConfig(0x00);                                                                 // Write Conf, (value) → void
                                                                                                      // bits 7:5 are forced to 0

            sensor.setTos(30.0);                                                                      // Set Tos, (celsius) → void
                                                                                                      // rounded to 0.5 °C, clamped to -55..+125 °C
            sensor.setThyst(28.0);                                                                    // Set Thyst, (celsius) → void
                                                                                                      // same 9-bit coding as Tos
            System.out.printf("Tos %.1f °C%n", sensor.getTos());                                      // Read Tos, () → double °C
                                                                                                      // 9 bits, 0.5 °C per LSB
            System.out.printf("Thyst %.1f °C%n", sensor.getThyst());                                  // Read Thyst, () → double °C
                                                                                                      // 9 bits, 0.5 °C per LSB

            sensor.setFaultQueue(2);                                                                  // Set fault queue, (count 1|2|4|6) → void
                                                                                                      // consecutive conversions before OS activates
            sensor.setOsPolarity(false);                                                              // Set OS polarity, (activeHigh) → void
                                                                                                      // OS_POL bit, false = active low
            sensor.setOsMode(true);                                                                   // Set OS mode, (interrupt) → void
                                                                                                      // OS_COMP_INT bit, true = interrupt mode

            sensor.shutdown();                                                                        // Shut down, () → void
                                                                                                      // SHUTDOWN bit, Temp keeps its last value
            System.out.printf("shutdown %b%n", sensor.isShutdown());                                  // Read shutdown state, () → boolean
                                                                                                      // Conf bit 0
            sensor.wake();                                                                            // Wake, () → void
                                                                                                      // next result after <= 100 ms
            Thread.sleep(100);

            sensor.onInterrupt(c -> System.out.printf("OS at %.3f °C%n", c));                         // Subscribe to OS, (callback) → void
                                                                                                      // OS pin edges, or a 1 s polling thread without a pin
            System.out.printf("OS active %b%n", sensor.pollInterrupt());                              // Poll the OS model, () → boolean
                                                                                                      // reads Temp (resets an interrupt-mode OS), Tos, Thyst
            Thread.sleep(3000);
            sensor.offInterrupt();                                                                    // Unsubscribe, () → void

            sensor.writeConfig(0x00);                                                                 // Write Conf, (value) → void
                                                                                                      // back to the power-on default
            sensor.setTos(80.0);                                                                      // Set Tos, (celsius) → void
            sensor.setThyst(75.0);                                                                    // Set Thyst, (celsius) → void
        }
    }
}
