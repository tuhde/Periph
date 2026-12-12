///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.rtc.PCF8563Full;

/** Exercises every method of the PCF8563 Full driver. */
public class Complete {
    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, PCF8563Full.DEFAULT_ADDRESS)) {  // open I²C bus, fixed device address, (bus, address) → I2CConnection
            var rtc = new PCF8563Full(connection);                                      // construct Full driver, (connection) → PCF8563Full
                                                                                        // reads the control registers as a bus check; no writes

            rtc.setDatetime(2026, 9, 23, 3, 14, 30, 0);                                 // Write calendar clock, (year 2000–2099, month, day, weekday 0=Sun, hour, minute, second) → void
                                                                                        // one burst 0x02–0x08; clears VL, C = 0
            var dt = rtc.getDatetime();                                                 // Read calendar clock, () → DateTime
                                                                                        // one burst read; the counters are frozen during the access
            boolean valid = rtc.clockValid();                                           // Query clock integrity, () → boolean
                                                                                        // false after power-up or a brown-out (VL = 1)
            rtc.clearVl();                                                              // Clear voltage-low flag, () → void
                                                                                        // rewrites the seconds value unchanged
            rtc.stop();                                                                 // Stop the clock, () → void
                                                                                        // STOP = 1; CLKOUT at 32.768 kHz keeps running
            rtc.start();                                                                // Release the clock, () → void

            rtc.setAlarm(new PCF8563Full.Alarm(0, 9, null, null));                      // Configure alarm, (Alarm(minute, hour, day, weekday); null = ignored) → void
                                                                                        // fires daily at 09:00
            var alarm = rtc.getAlarm();                                                 // Read alarm, () → Alarm
                                                                                        // disabled fields decode as null
            boolean af = rtc.alarmFlag();                                               // Read alarm flag, () → boolean
            rtc.clearAlarmFlag();                                                       // Clear alarm flag, () → void
                                                                                        // writes AF = 0 and TF = 1 (unchanged)
            rtc.disableAlarm();                                                         // Disable alarm, () → void
                                                                                        // all AE_x = 1 and AIE = 0

            rtc.configureTimer(10, PCF8563Full.SourceClock.HZ_1, false);                // Start countdown timer, (value 1–255, sourceClock, pulsed) → void
                                                                                        // 10 / 1 Hz = 10 s period, then TF is set
            int remaining = rtc.readTimer();                                            // Read timer counter, () → int
                                                                                        // live value, read twice until consistent
            boolean tf = rtc.timerFlag();                                               // Read timer flag, () → boolean
            rtc.clearTimerFlag();                                                       // Clear timer flag, () → void
            rtc.disableTimer();                                                         // Stop timer, () → void
                                                                                        // TE = 0, TD = 11 (1/60 Hz) for power saving

            rtc.setClockOutput(1);                                                      // Drive CLKOUT, (frequencyHz 32768|1024|32|1|null) → void
                                                                                        // 1 Hz square wave on the open-drain CLKOUT pin
            rtc.setClockOutput(null);                                                   // Drive CLKOUT, (frequencyHz 32768|1024|32|1|null) → void
                                                                                        // null = high impedance, saves power
            rtc.setCentury(0);                                                          // Write century bit, (value 0|1) → void
                                                                                        // toggled by the chip at the 99 → 00 rollover

            rtc.onInterrupt(flags -> System.out.printf("interrupt flags=0x%02X%n", flags));  // Subscribe to interrupts, (callback) → void
                                                                                        // falls back to 1 s polling when no INT pin is wired
            rtc.enableInterrupt(PCF8563Full.SOURCE_ALARM | PCF8563Full.SOURCE_TIMER);  // Enable sources, (source) → void
                                                                                        // sets AIE and TIE
            int flags = rtc.pollInterrupt();                                            // Poll & clear flags, () → int
                                                                                        // returns AF/TF and clears the ones that were set
            rtc.disableInterrupt(PCF8563Full.SOURCE_ALARM | PCF8563Full.SOURCE_TIMER); // Disable sources, (source) → void
            rtc.offInterrupt();                                                         // Unsubscribe, () → void

            System.out.printf("%04d-%02d-%02d %02d:%02d:%02d valid=%b%n",
                    dt.year(), dt.month(), dt.day(), dt.hour(), dt.minute(), dt.second(), valid);
            System.out.printf("alarm %s af=%b timer=%d tf=%b flags=0x%02X%n", alarm, af, remaining, tf, flags);
        }
    }
}
