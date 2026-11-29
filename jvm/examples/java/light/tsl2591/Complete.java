///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-java:1.6.1

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.light.Tsl2591Full;
import it.uhde.periph.chips.light.Tsl2591Minimal;

/**
 * Complete example: exercise every method in the public API. Reads lux and the raw channel
 * counts, changes gain and integration time, auto-gains, computes lux from raw counts, reads
 * the status, programs both threshold windows, persistence and sleep-after-interrupt, uses the
 * special-function interrupt commands and interrupt delivery, then powers down, up and resets.
 */
public class Complete {
    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, Tsl2591Full.DEFAULT_ADDRESS)) {               // open I²C bus, device address, (bus, address=0x29) → I2CConnection
            var sensor = new Tsl2591Full(connection);                                              // construct driver, (connection) → Tsl2591Full
            // checks ID 0x50, CONFIG ← 0x10 (medium, 100 ms), ENABLE ← 0x03, waits for AVALID

            System.out.printf("ID 0x%02X%n", sensor.deviceId());                                   // Read the ID register, () → int
            // 0x50 for the TSL2591 / TSL25911
            System.out.println(sensor.read());                                                     // Read illuminance, () → double lux
            // throws SaturatedException on a saturated channel
            System.out.println(sensor.readLux());                                                  // Read illuminance, () → double lux
            // same as read()
            int[] ch = sensor.readRaw();                                                           // Read both channels, () → int[] {ch0, ch1}
            // one block read at 0xB4: ch0 visible+IR, ch1 IR
            System.out.println(ch[0] + " " + ch[1]);
            System.out.println(sensor.luxFromRaw(ch[0], ch[1], Tsl2591Minimal.GAIN_MEDIUM, Tsl2591Minimal.ATIME_100MS));  // Lux from counts, (ch0, ch1, gain, atime) → double lux
            // pure computation of the ams formula, no bus access
            System.out.println(Tsl2591Minimal.calculateLux(ch[0], ch[1], Tsl2591Minimal.GAIN_MEDIUM, Tsl2591Minimal.ATIME_100MS));  // Lux from counts, (ch0, ch1, gain, atime) → double lux
            // static form of luxFromRaw()
            System.out.println(Tsl2591Minimal.saturationCount(Tsl2591Minimal.ATIME_100MS));       // Full-scale count, (atime) → int
            // 36863 at 100 ms, 65535 at 200 ms and longer

            sensor.setGain(Tsl2591Minimal.GAIN_HIGH);                                              // Set ADC gain, (gain GAIN_LOW…GAIN_MAX) → void
            // ≈ 428×; restarts the integration
            System.out.println(sensor.getGain());                                                  // Current gain, () → int
            // GAIN_LOW 0x00 … GAIN_MAX 0x30
            sensor.setIntegrationTime(Tsl2591Minimal.ATIME_300MS);                                 // Set integration time, (atime 0–5) → void
            // 300 ms; restarts the integration
            System.out.println(sensor.getIntegrationTime());                                       // Current integration setting, () → int
            // ATIME_100MS 0 … ATIME_600MS 5
            System.out.println(sensor.integrationTime());                                          // Integration time, () → double s
            // (ATIME + 1) × 0.1
            System.out.println(sensor.autoGain());                                                 // Auto-gain, (minCount=100, maxCount=30000) → int
            // steps the gain until ch0 lies within the limits
            sensor.setIntegrationTime(Tsl2591Minimal.ATIME_100MS);

            System.out.println(sensor.dataValid());                                                // Integration complete, () → boolean
            // STATUS.AVALID
            System.out.println(sensor.status());                                                   // Decoded status, () → Status
            // avalid, aint, npintr

            sensor.setThresholds(100, 20000);                                                      // Set persist window, (low, high counts, noPersist=false) → void
            // AILT/AIHT, compared with channel 0
            sensor.setThresholds(50, 30000, true);                                                 // Set no-persist window, (low, high, noPersist=true) → void
            // NPAILT/NPAIHT, bypasses the persist filter
            sensor.setPersistence(3);                                                              // Persist filter, (cycles 0–60) → void
            // 3 consecutive out-of-range cycles raise AINT
            sensor.setSleepAfterInterrupt(false);                                                  // Sleep after interrupt, (enabled) → void
            // ENABLE.SAI: power down after an interrupt cycle
            sensor.enableInterrupt(Tsl2591Full.SOURCE_ALS);                                        // Enable interrupt source, (source) → void
            // ENABLE.AIEN drives INT on AINT
            sensor.forceInterrupt();                                                               // Force an interrupt, () → void
            // special function 0xE4 sets AINT and NPINTR
            System.out.println(sensor.pollInterrupt());                                            // Pending sources, () → int
            // reads STATUS and clears what it reports
            sensor.clearInterrupt(false, true);                                                    // Clear interrupts, (noPersist=false, both=false) → void
            // 0xE6 ALS, 0xEA no-persist, 0xE7 both
            sensor.onInterrupt(s -> System.out.printf("interrupt 0x%02X%n", s));                   // Subscribe, (callback(status), intPin=null) → void
            // falling edge on INT, or a polling thread once per integration
            Thread.sleep(10000);
            sensor.offInterrupt();                                                                 // Unsubscribe, () → void
            sensor.disableInterrupt(Tsl2591Full.SOURCE_ALS | Tsl2591Full.SOURCE_NO_PERSIST);       // Disable interrupt sources, (source) → void
            // clears ENABLE.AIEN / NPIEN

            sensor.disable();                                                                      // Power down, () → void
            // ENABLE.PON = AEN = 0
            sensor.enable();                                                                       // Power up, () → void
            // ENABLE.PON | AEN; first data after one integration
            sensor.setGain(Tsl2591Minimal.GAIN_LOW);
            sensor.reset();                                                                        // Reset the chip, () → void
            // CONFIG.SRESET, then the Minimal defaults again
            System.out.println(sensor.read());
        }
    }
}
