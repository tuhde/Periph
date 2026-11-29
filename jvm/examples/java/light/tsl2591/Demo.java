///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.0
//DEPS it.uhde:periph-java:1.6.0

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.light.Tsl2591Full;
import it.uhde.periph.chips.light.Tsl2591Minimal;

/**
 * Demo: a wide-range light meter. Prints the ID, reads raw counts and lux once a second for 15 s
 * at medium gain, auto-gains while you cover and uncover the sensor, compares the lux estimate
 * across all gains and three integration times, sets a threshold window with persistence 3 and
 * reports the lux whenever it is left, shows the no-persist interrupt, forced interrupts,
 * sleep-after-interrupt, power control and reset.
 */
public class Demo {
    static String gainName(int gain) {
        switch (gain) {
            case Tsl2591Minimal.GAIN_LOW: return "low";
            case Tsl2591Minimal.GAIN_MEDIUM: return "medium";
            case Tsl2591Minimal.GAIN_HIGH: return "high";
            default: return "max";
        }
    }

    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, Tsl2591Full.DEFAULT_ADDRESS)) {               // open I²C bus, device address, (bus, address=0x29) → I2CConnection
            var sensor = new Tsl2591Full(connection);                                              // construct driver, (connection) → Tsl2591Full
            System.out.printf("ID 0x%02X%n", sensor.deviceId());                                   // Read the ID register, () → int

            // --- Light meter at the default medium gain ---
            // Medium gain and 100 ms suit indoor light; both channels are read in one
            // block so the pair always belongs to the same integration.
            for (int i = 0; i < 15; i++) {
                int[] ch = sensor.readRaw();                                                       // Read both channels, () → int[] {ch0, ch1}
                double lux = sensor.read();                                                        // Read illuminance, () → double lux
                System.out.printf("ch0 %5d  ch1 %5d  %9.2f lx%n", ch[0], ch[1], lux);
                Thread.sleep(1000);
            }

            // --- Auto-gain: cover and uncover the sensor ---
            // The gain steps up in darkness and down in bright light until channel 0
            // lies between 100 and 30 000 counts.
            for (int i = 0; i < 10; i++) {
                int gain = sensor.autoGain();                                                      // Auto-gain, (minCount=100, maxCount=30000) → int
                double lux = sensor.readLux();                                                     // Read illuminance, () → double lux
                System.out.printf("gain %-6s  %.1f s  %9.2f lx%n", gainName(gain), sensor.integrationTime(), lux);  // Integration time, () → double s
                Thread.sleep(1000);
            }

            // --- Compare the lux estimate across settings on a constant light ---
            // Every gain/integration pair should give about the same lux; saturated
            // settings are reported instead of a meaningless value.
            for (int atime : new int[]{Tsl2591Minimal.ATIME_100MS, Tsl2591Minimal.ATIME_200MS, Tsl2591Minimal.ATIME_400MS}) {
                sensor.setIntegrationTime(atime);                                                  // Set integration time, (atime 0–5) → void
                for (int gain : new int[]{Tsl2591Minimal.GAIN_LOW, Tsl2591Minimal.GAIN_MEDIUM, Tsl2591Minimal.GAIN_HIGH, Tsl2591Minimal.GAIN_MAX}) {
                    sensor.setGain(gain);                                                          // Set ADC gain, (gain) → void
                    int[] ch = sensor.readRaw();                                                   // Read both channels, () → int[] {ch0, ch1}
                    int ms = (sensor.getIntegrationTime() + 1) * 100;                              // Current integration setting, () → int
                    try {
                        double lux = sensor.readLux();                                             // Read illuminance, () → double lux
                        double calc = sensor.luxFromRaw(ch[0], ch[1], gain, atime);                // Lux from counts, (ch0, ch1, gain, atime) → double lux
                        System.out.printf("%d ms  %-6s  %9.2f lx  (formula %9.2f)%n", ms, gainName(sensor.getGain()), lux, calc);  // Current gain, () → int
                    } catch (Tsl2591Minimal.SaturatedException e) {
                        System.out.printf("%d ms  %-6s  saturated%n", ms, gainName(gain));
                    }
                }
            }
            sensor.setIntegrationTime(Tsl2591Minimal.ATIME_100MS);
            sensor.setGain(Tsl2591Minimal.GAIN_MEDIUM);

            // --- Alarm: report the lux whenever the window is left ---
            // A window of ±50 % around the current channel-0 count with persistence 3
            // ignores short flickers; cover the sensor to trigger it.
            int ch0 = sensor.readRaw()[0];
            int low = ch0 / 2;
            int high = Math.min(65535, ch0 * 3 / 2);
            sensor.setThresholds(low, high);                                                       // Set persist window, (low, high, noPersist=false) → void
            sensor.setPersistence(3);                                                              // Persist filter, (cycles 0–60) → void
            sensor.clearInterrupt(false, true);                                                    // Clear interrupts, (noPersist=false, both=false) → void
            sensor.enableInterrupt(Tsl2591Full.SOURCE_ALS);                                        // Enable interrupt source, (source) → void
            sensor.onInterrupt(s -> {                                                              // Subscribe, (callback(status), intPin=null) → void
                try {
                    System.out.printf("left window: %.2f lx%n", sensor.readLux());
                } catch (Exception e) {
                    System.out.println("left window: " + e.getMessage());
                }
            });
            System.out.println("cover the sensor now");
            Thread.sleep(10000);
            sensor.offInterrupt();                                                                 // Unsubscribe, () → void
            for (int i = 0; i < 5; i++) {
                System.out.printf("pending 0x%02X%n", sensor.pollInterrupt());                     // Pending sources, () → int
                Thread.sleep(1000);
            }
            sensor.disableInterrupt(Tsl2591Full.SOURCE_ALS);                                       // Disable interrupt source, (source) → void

            // --- No-persist interrupt ---
            // The no-persist window fires after a single integration outside it.
            sensor.setThresholds(low, high, true);                                                 // Set no-persist window, (low, high, noPersist=true) → void
            sensor.enableInterrupt(Tsl2591Full.SOURCE_NO_PERSIST);                                 // Enable interrupt source, (source) → void
            System.out.println("cover the sensor briefly");
            for (int i = 0; i < 5; i++) {
                System.out.println("no-persist pending " + sensor.status().npintr);                // Decoded status, () → Status
                Thread.sleep(1000);
            }
            sensor.clearInterrupt(true, false);                                                    // Clear interrupts, (noPersist=false, both=false) → void
            sensor.disableInterrupt(Tsl2591Full.SOURCE_NO_PERSIST);                                // Disable interrupt source, (source) → void

            // --- Forced interrupt and sleep-after-interrupt ---
            // 0xE4 sets both interrupt flags by software; with SAI set the chip powers
            // down after an interrupt cycle until the interrupt is cleared.
            sensor.forceInterrupt();                                                               // Force an interrupt, () → void
            System.out.println("forced " + sensor.status());                                       // Decoded status, () → Status
            sensor.clearInterrupt(false, true);                                                    // Clear interrupts, (noPersist=false, both=false) → void
            sensor.setSleepAfterInterrupt(true);                                                   // Sleep after interrupt, (enabled) → void
            sensor.setSleepAfterInterrupt(false);                                                  // Sleep after interrupt, (enabled) → void

            // --- Power control and reset ---
            // disable() powers the chip down; enable() restarts conversion and the first
            // reading waits one integration. reset() restores the Minimal defaults.
            sensor.disable();                                                                      // Power down, () → void
            System.out.println("valid after disable " + sensor.dataValid());                       // Integration complete, () → boolean
            sensor.enable();                                                                       // Power up, () → void
            System.out.printf("%.2f lx%n", sensor.read());                                         // Read illuminance, () → double lux
            sensor.reset();                                                                        // Reset the chip, () → void
            System.out.println("after reset gain " + gainName(sensor.getGain()) + " atime " + sensor.getIntegrationTime());  // Current settings, () → int
        }
    }
}
