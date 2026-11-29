///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.0
//DEPS it.uhde:periph-java:1.6.0

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.light.Vcnl4200Full;
import it.uhde.periph.chips.light.Vcnl4200Minimal;

import java.util.Arrays;

public class Complete {
    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, Vcnl4200Minimal.DEFAULT_ADDRESS)) {           // open I²C bus, device address, (bus, address=0x51) → I2CConnection
            var sensor = new Vcnl4200Full(connection);                                             // construct driver, (connection) → Vcnl4200Full
            // checks ID 0x1058, ALS 50 ms on, PS 16 bit / duty 1/160 / 50 mA on

            System.out.printf("id 0x%04X%n", sensor.deviceId());                                   // Read the ID register, () → int
            // 0x1058 for the VCNL4200 (bits 11:8 = version code)
            System.out.println(sensor.readProximity());                                            // Read proximity, () → int counts
            // PS_DATA; larger = closer
            System.out.println(sensor.readLux());                                                  // Read ambient light, () → double lux
            // ALS_DATA × sensitivity of the current integration time
            System.out.println(sensor.readAls());                                                  // Read raw ALS, () → int counts
            // ALS_DATA, 0–65535
            System.out.println(sensor.readWhite());                                                // Read raw white channel, () → int counts
            // WHITE_DATA, 0–65535
            System.out.println(Vcnl4200Minimal.alsSensitivity(400));                               // ALS resolution, (milliseconds) → double lx/count
            // 0.024, 0.012, 0.006, 0.003 lx/count
            System.out.println(Vcnl4200Minimal.alsMaxRange(400));                                  // ALS range, (milliseconds) → double lx
            // 1573, 786, 393, 197 lx

            sensor.setAlsIntegrationTime(100);                                                     // ALS integration time, (milliseconds 50/100/200/400) → void
            // 100 ms = 0.012 lx/count, 786 lx range
            System.out.println(sensor.getAlsIntegrationTime());                                    // ALS integration time, () → int ms
            // read back from ALS_CONF
            sensor.setAlsPersistence(2);                                                           // ALS persistence, (count 1/2/4/8) → void
            // consecutive results outside the window
            sensor.setAlsInterruptChannel(false);                                                  // ALS interrupt channel, (white) → void
            // false = ALS channel, true = white channel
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
            sensor.setPsDuty(160);                                                                 // IRED duty, (ratio 160/320/640/1280) → void
            // on/off ratio 1/160
            sensor.setPsIntegrationTime(2);                                                        // PS integration time, (t 1/1.5/2/4/8/9) → void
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
            sensor.setPsSunlight(true);                                                            // Sunlight, (cancel[, doubleImmunity, capability1_5x, outputFF]) → void
            // PS_SC_EN; the flags set PS_SC_ADV, PS_SP and PS_SPO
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
            sensor.enableInterrupt(Vcnl4200Minimal.SOURCE_ALS_HIGH | Vcnl4200Minimal.SOURCE_PS_CLOSE);  // Enable sources, (source) → void
            // ALS_INT_EN covers both ALS sources; IllegalStateException in logic-output mode
            System.out.println(sensor.pollInterrupt());                                            // Pending flags, () → int
            // reads and clears INT_FLAG
            sensor.onInterrupt(f -> System.out.printf("interrupt 0x%02X%n", f));                   // Subscribe, (callback(flags), intPin=null) → void
            // falling edge on INT, or poll every 100 ms
            Thread.sleep(10000);
            sensor.offInterrupt();                                                                 // Unsubscribe, () → void
            sensor.disableInterrupt(Vcnl4200Minimal.SOURCE_ALS_HIGH | Vcnl4200Minimal.SOURCE_ALS_LOW
                    | Vcnl4200Minimal.SOURCE_PS_CLOSE | Vcnl4200Minimal.SOURCE_PS_AWAY);           // Disable sources, (source) → void
            // clears ALS_INT_EN and PS_INT
        }
    }
}
