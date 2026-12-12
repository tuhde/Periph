///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0
import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.rtc.Ds1371Full;

import java.util.Arrays;

public class Complete {
    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, Ds1371Full.DEFAULT_ADDRESS)) {         // open I²C bus, fixed device address, (bus, address) → I2CConnection
            var rtc = new Ds1371Full(connection);                                           // Create DS1371 Full driver, (connection) → Ds1371Full

            rtc.setSeconds(1798761600L);                                                    // Write 32-bit counter, (seconds) → void
                                                                                            // one 4-byte write; resets the divider chain and clears OSF
            long seconds = rtc.getSeconds();                                                // Read 32-bit counter, () → long s
            rtc.setDatetime(2027, 1, 1, 5, 12, 0, 0);                                       // Write UTC date/time, (year, month, day, weekday, hour, minute, second) → void
                                                                                            // converted to Unix seconds; weekday is only range-checked
            var dt = rtc.getDatetime();                                                     // Read UTC date/time, () → DateTime

            boolean stopped = rtc.oscillatorStopped();                                      // Read oscillator stop flag, () → boolean
            rtc.clearOscillatorFlag();                                                      // Clear OSF, () → void
            rtc.stopOscillator();                                                           // Stop oscillator (EOSC = 1), () → void
                                                                                            // low-power standby; the counter halts and OSF is set
            rtc.startOscillator();                                                          // Start oscillator (EOSC = 0), () → void
            int control = rtc.getControl();                                                 // Read CONTROL, () → int

            rtc.setSquareWave(1);                                                           // Square wave on SQW/INT, (frequencyHz: 1/4096/8192/32768/null) → void
                                                                                            // INTCN = 0; null selects interrupt mode with AIE = 0 (pin idle)

            rtc.disableAlarm();                                                             // Disable counter (WACE = AIE = 0), () → void
            rtc.writeRam(new byte[]{0x12, 0x34, 0x56});                                     // Write the 3 counter bytes as RAM, (data[3]) → void
            byte[] ram = rtc.readRam();                                                     // Read the 3 counter bytes as RAM, () → byte[3]

            rtc.setAlarm(5, true);                                                          // Periodic alarm, (seconds: 1..16777215, enableInterrupt) → void
                                                                                            // AF is set every 5 s; SQW/INT low until AF is cleared
            boolean flag = rtc.alarmFlag();                                                 // Read AF, () → boolean
            rtc.clearAlarmFlag();                                                           // Clear AF, () → void

            rtc.setWatchdog(2048);                                                          // Arm watchdog, (ticks: 1..16777215) → void
                                                                                            // timeout = ticks / 4096 s = 0.5 s; WDS must be low
            rtc.feedWatchdog();                                                             // Reload watchdog, () → void
            int ticks = rtc.getWatchdog();                                                  // Read counter seed, () → int
                                                                                            // reading the counter also reloads the watchdog

            rtc.onInterrupt(status -> System.out.printf("alarm status 0x%02X%n", status));  // Subscribe to interrupts, (callback) → void
                                                                                            // callback gets the pre-clear STATUS byte when AF was set
            rtc.enableInterrupt(Ds1371Full.SOURCE_ALARM);                                   // Alarm/watchdog mode + INTCN/AIE/WACE, (source) → void
            int status = rtc.pollInterrupt();                                               // Read STATUS and clear AF, () → int
            rtc.disableInterrupt(Ds1371Full.SOURCE_ALARM);                                  // Clear AIE, WACE and INTCN, (source) → void
            rtc.offInterrupt();                                                             // Unsubscribe, () → void

            System.out.printf("seconds %d %s osf %b control 0x%02X%n", seconds, dt, stopped, control);
            System.out.printf("ram %s af %b watchdog %d status 0x%02X%n", Arrays.toString(ram), flag, ticks, status);
        }
    }
}
