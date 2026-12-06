///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.light.Vcnl4200Full;
import it.uhde.periph.chips.light.Vcnl4200Minimal;

import java.util.Arrays;

/**
 * Presence-activated display light: prints the ID and settings, reads proximity and lux
 * every 0.2 s for 10 s, calibrates the cancellation with nothing in front of the sensor,
 * reports close/away and room-light events for 15 s, steps through the ALS integration
 * times, the PS resolutions and IRED currents, shows active-force mode and the logic
 * output, then powers both sensors down.
 */
public class Demo {
    static final int ALL = Vcnl4200Minimal.SOURCE_PS_CLOSE | Vcnl4200Minimal.SOURCE_PS_AWAY
            | Vcnl4200Minimal.SOURCE_ALS_HIGH | Vcnl4200Minimal.SOURCE_ALS_LOW;

    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, Vcnl4200Minimal.DEFAULT_ADDRESS)) {           // open I²C bus, device address, (bus, address=0x51) → I2CConnection
            var sensor = new Vcnl4200Full(connection);                                             // construct driver, (connection) → Vcnl4200Full
            System.out.printf("ID 0x%04X%n", sensor.deviceId());                                   // Read the ID register, () → int
            System.out.println("ALS integration " + sensor.getAlsIntegrationTime() + " ms");       // ALS integration time, () → int ms

            /* Live readings: move a hand towards the sensor. The proximity count rises as
               more IRED light is reflected; the lux value follows the room light. */
            for (int i = 0; i < 50; i++) {
                int p = sensor.readProximity();                                                    // Read proximity, () → int counts
                double lx = sensor.readLux();                                                      // Read ambient light, () → double lux
                int w = sensor.readWhite();                                                        // Read raw white channel, () → int counts
                int a = sensor.readAls();                                                          // Read raw ALS, () → int counts
                System.out.printf("proximity %5d  %8.1f lx  white %5d  als %5d%n", p, lx, w, a);
                Thread.sleep(200);
            }

            /* Calibrate the cancellation: with nothing in front of the sensor the count is
               cross talk from the cover glass; subtracting it makes "no target" read close to 0. */
            System.out.println("remove any object in front of the sensor");
            Thread.sleep(3000);
            int sum = 0;
            for (int i = 0; i < 8; i++) sum += sensor.readProximity();
            sensor.setPsCancellation(sum / 8);                                                     // Cancellation, (level 0–65535) → void
            System.out.println("cancellation level " + sum / 8);

            /* Close/away window: above the high threshold the PS reports "close", below the
               low threshold "away"; persistence 2 ignores single noisy samples and smart
               persistence keeps the response fast. The ALS window reports a change of the
               room light. */
            sensor.setPsThresholds(300, 1000);                                                     // PS window, (low away, high close) → void
            System.out.println("PS window " + Arrays.toString(sensor.getPsThresholds()));          // PS window, () → int[] {low, high}
            sensor.setPsPersistence(2);                                                            // PS persistence, (count 1–4) → void
            sensor.setPsSmartPersistence(true);                                                    // Smart persistence, (on) → void
            sensor.setPsSunlight(true, true, false, false);                                        // Sunlight, (cancel, doubleImmunity, capability1_5x, outputFF) → void
            int als = sensor.readAls();
            sensor.setAlsThresholds(als / 2, Math.min(65535, als * 2));                            // ALS window, (low, high counts) → void
            System.out.println("ALS window " + Arrays.toString(sensor.getAlsThresholds()));        // ALS window, () → int[] {low, high}
            sensor.setAlsPersistence(4);                                                           // ALS persistence, (count 1/2/4/8) → void
            sensor.setAlsInterruptChannel(false);                                                  // ALS interrupt channel, (white) → void
            sensor.status();                                                                       // Interrupt flags, () → int (clears stale flags)
            sensor.enableInterrupt(ALL);                                                           // Enable sources, (source) → void
            sensor.onInterrupt(flags -> {                                                          // Subscribe, (callback(flags), intPin=null) → void
                if ((flags & Vcnl4200Minimal.SOURCE_PS_CLOSE) != 0) System.out.println("close: wake the display");
                if ((flags & Vcnl4200Minimal.SOURCE_PS_AWAY) != 0) System.out.println("away: dim the display");
                if ((flags & (Vcnl4200Minimal.SOURCE_ALS_HIGH | Vcnl4200Minimal.SOURCE_ALS_LOW)) != 0) {
                    System.out.println("room light changed");
                }
                if ((flags & Vcnl4200Minimal.FLAG_SUNLIGHT_PROTECT) != 0) System.out.println("PS sunlight protection");
                if ((flags & Vcnl4200Minimal.FLAG_PS_SATURATED) != 0) System.out.println("PS saturated");
            });
            System.out.println("wave a hand in front of the sensor for 15 s");
            Thread.sleep(15000);
            sensor.offInterrupt();                                                                 // Unsubscribe, () → void
            System.out.println("pending " + sensor.pollInterrupt());                               // Pending flags, () → int
            sensor.disableInterrupt(ALL);                                                          // Disable sources, (source) → void

            /* ALS integration times: longer integration gives finer resolution but a
               smaller range. */
            for (int ms : new int[]{50, 100, 200, 400}) {
                sensor.setAlsIntegrationTime(ms);                                                  // ALS integration time, (milliseconds) → void
                Thread.sleep(ms * 2L);
                System.out.printf("%3d ms  %.4f lx/count  range %7.1f lx  %8.2f lx%n", ms,
                        Vcnl4200Minimal.alsSensitivity(ms), Vcnl4200Minimal.alsMaxRange(ms), sensor.readLux());  // ALS resolution / range, (milliseconds) → double
            }
            sensor.setAlsIntegrationTime(50);

            /* PS resolution and IRED current: 12-bit output saturates at 4095; a higher IRED
               current reaches further but costs current (average = pulse current × duty ratio). */
            for (int bits : new int[]{12, 16}) {
                sensor.setPsResolution(bits);                                                      // PS resolution, (bits 12/16) → void
                for (int ma : new int[]{50, 75, 100, 120, 140, 160, 180, 200}) {
                    sensor.setLedCurrent(ma);                                                      // IRED current, (milliamperes) → void
                    Thread.sleep(50);
                    System.out.printf("%d bit  %3d mA  proximity %5d%n", bits, ma, sensor.readProximity());
                }
            }
            sensor.setLedCurrent(50);
            sensor.setPsDuty(320);                                                                 // IRED duty, (ratio 160/320/640/1280) → void
            sensor.setPsIntegrationTime(1.5);                                                      // PS integration time, (t) → void
            sensor.setPsMultiPulse(2);                                                             // Multi-pulse, (count 1/2/4/8) → void

            /* Active force: the PS stays in standby and measures only when triggered, the
               lowest-power way to sample proximity. */
            sensor.setPsActiveForce(true);                                                         // Active-force mode, (on) → void
            for (int i = 0; i < 5; i++) {
                System.out.println("triggered proximity " + sensor.triggerPs());                   // One PS measurement, () → int counts
                Thread.sleep(500);
            }
            sensor.setPsActiveForce(false);

            /* Logic output: INT follows the close/away state directly, e.g. to gate a
               backlight without the host. */
            sensor.setPsLogicOutput(true);                                                         // Logic-output mode, (on) → void
            System.out.println("INT is now a close/away output for 5 s");
            Thread.sleep(5000);
            sensor.setPsLogicOutput(false);

            /* Shut down: both sensors stop measuring; the IRED is off. */
            sensor.psDisable();                                                                    // PS off, () → void
            sensor.alsDisable();                                                                   // ALS off, () → void
            sensor.psEnable();                                                                     // PS on, () → void
            sensor.alsEnable();                                                                    // ALS on, () → void
            sensor.psDisable();
            sensor.alsDisable();
            System.out.println("both sensors shut down");
        }
    }
}
