///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-java:1.6.1

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.light.Vcnl4040Full;
import it.uhde.periph.chips.light.Vcnl4040Minimal;

import java.util.Arrays;

public class Complete {
    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, Vcnl4040Minimal.DEFAULT_ADDRESS)) {           // open I²C bus, device address, (bus, address=0x60) → I2CConnection
            var sensor = new Vcnl4040Full(connection);                                             // construct driver, (connection) → Vcnl4040Full
            // checks ID 0x0186, ALS 80 ms on, PS 16 bit / duty 1/160 / 50 mA on

            System.out.printf("id 0x%04X%n", sensor.deviceId());                                   // Read the ID register, () → int
            // 0x0186 for the VCNL4040
            System.out.println(sensor.readProximity());                                            // Read proximity, () → int counts
            // PS_DATA; larger = closer
            System.out.println(sensor.readLux());                                                  // Read ambient light, () → double lux
            // ALS_DATA × sensitivity of the current integration time
            System.out.println(sensor.readAls());                                                  // Read raw ALS, () → int counts
            // ALS_DATA, 0–65535
            sensor.setWhiteChannel(true);                                                          // White channel, (on) → void
            // WHITE_EN is active low: true writes 0
            Thread.sleep(100);
            System.out.println(sensor.readWhite());                                                // Read raw white channel, () → int counts
            // WHITE_DATA, 0–65535
            System.out.println(Vcnl4040Minimal.alsSensitivity(640));                               // ALS resolution, (milliseconds) → double lx/count
            // 0.1, 0.05, 0.025, 0.0125 lx/count
            System.out.println(Vcnl4040Minimal.alsMaxRange(640));                                  // ALS range, (milliseconds) → double lx
            // 65535 × sensitivity

            sensor.setAlsIntegrationTime(160);                                                     // ALS integration time, (milliseconds 80/160/320/640) → void
            // 160 ms = 0.05 lx/count, 3276.8 lx range
            System.out.println(sensor.getAlsIntegrationTime());                                    // ALS integration time, () → int ms
            // read back from ALS_CONF
            sensor.setAlsPersistence(2);                                                           // ALS persistence, (count 1/2/4/8) → void
            // consecutive results outside the window
            sensor.setAlsThresholds(1000, 20000);                                                  // ALS window, (low, high counts 0–65535) → void
            // counts = lux / sensitivity
            System.out.println(Arrays.toString(sensor.getAlsThresholds()));                        // ALS window, () → int[] {low, high}
            // ALS_THDL, ALS_THDH
            sensor.alsDisable();                                                                   // ALS off, () → void
            // ALS_SD = 1
            sensor.alsEnable();                                                                    // ALS on, () → void
            // ALS_SD = 0; next result after one integration

            sensor.setPsResolution(16);                                                            // PS resolution, (bits 12/16) → void
            // set before the thresholds
            sensor.setPsDuty(160);                                                                 // IRED duty, (ratio 40/80/160/320) → void
            // on/off ratio 1/160
            sensor.setPsIntegrationTime(2);                                                        // PS integration time, (t 1/1.5/2/2.5/3/3.5/4/8) → void
            // in units of T
            sensor.setPsPersistence(2);                                                            // PS persistence, (count 1–4) → void
            // consecutive hits for an interrupt
            sensor.setPsMultiPulse(2);                                                             // Multi-pulse, (count 1/2/4/8) → void
            // IRED pulses per measurement
            sensor.setLedCurrent(100);                                                             // IRED current, (milliamperes 50–200) → void
            // 50, 75, 100, 120, 140, 160, 180 or 200 mA
            sensor.setPsThresholds(1000, 3000);                                                    // PS window, (low away, high close) → void
            // 0–4095 at 12 bit
            System.out.println(Arrays.toString(sensor.getPsThresholds()));                         // PS window, () → int[] {low, high}
            // PS_THDL, PS_THDH
            sensor.setPsCancellation(0);                                                           // Cancellation, (level 0–65535) → void
            // subtracted from every PS result
            sensor.setPsSunlightCancel(true);                                                      // Sunlight cancellation, (on) → void
            // PS_SC_EN
            sensor.setPsSmartPersistence(true);                                                    // Smart persistence, (on) → void
            // faster response with persistence > 1
            sensor.psDisable();                                                                    // PS off, () → void
            // PS_SD = 1
            sensor.psEnable();                                                                     // PS on, () → void
            // PS_SD = 0

            sensor.setPsActiveForce(true);                                                         // Active-force mode, (on) → void
            // PS measures only on trigger
            System.out.println(sensor.triggerPs());                                                // One PS measurement, () → int counts
            // writes PS_TRIG, waits 20 ms, reads PS_DATA
            sensor.setPsActiveForce(false);
            sensor.setPsLogicOutput(true);                                                         // Logic-output mode, (on) → void
            // INT low while close, high once away
            Thread.sleep(1000);
            sensor.setPsLogicOutput(false);

            System.out.println(sensor.status());                                                   // Interrupt flags, () → int
            // INT_FLAG high byte; reading clears it
            sensor.enableInterrupt(Vcnl4040Minimal.SOURCE_ALS_HIGH | Vcnl4040Minimal.SOURCE_PS_CLOSE);  // Enable sources, (source) → void
            // ALS_INT_EN covers both ALS sources; IllegalStateException in logic-output mode
            System.out.println(sensor.pollInterrupt());                                            // Pending flags, () → int
            // reads and clears INT_FLAG
            sensor.onInterrupt(f -> System.out.printf("interrupt 0x%02X%n", f));                   // Subscribe, (callback(flags), intPin=null) → void
            // falling edge on INT, or poll every 100 ms
            Thread.sleep(10000);
            sensor.offInterrupt();                                                                 // Unsubscribe, () → void
            sensor.disableInterrupt(Vcnl4040Minimal.SOURCE_ALS_HIGH | Vcnl4040Minimal.SOURCE_ALS_LOW
                    | Vcnl4040Minimal.SOURCE_PS_CLOSE | Vcnl4040Minimal.SOURCE_PS_AWAY);           // Disable sources, (source) → void
            // clears ALS_INT_EN and PS_INT
        }
    }
}
