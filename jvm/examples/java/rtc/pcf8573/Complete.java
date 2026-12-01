///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-java:1.6.1

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.rtc.PCF8573Full;
import it.uhde.periph.chips.rtc.PCF8573Minimal;

/** Exercises every public method of the PCF8573 Full driver. */
public class Complete {
    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, PCF8573Minimal.DEFAULT_ADDRESS)) {  // open I²C bus, (bus, address 0x68) → I2CConnection
            var rtc = new PCF8573Full(connection);                                         // Create PCF8573 Full driver, (connection) → PCF8573Full
                                                                                           // no bus access in the constructor

            rtc.setTime(9, 23, 14, 30);                                                    // Set the clock, (month 1–12, day 1–31, hour 0–23, minute 0–59) → void
                                                                                           // one execute-address write, then prescaler reset; clears POWF
            var now = rtc.getTime();                                                       // Read the clock, () → Time
                                                                                           // no seconds, weekday or year on this chip
            boolean failed = rtc.powerFailed();                                            // Read the power-fail flag, () → boolean
                                                                                           // latched; the counters are undefined after a power failure
            rtc.clearPowerFailed();                                                        // Clear the power-fail flag, () → void
                                                                                           // rewrites the time counter unchanged
            var flags = rtc.readFlags();                                                   // Read the flags byte, () → Flags(noda, comp, powf, secLevel, minLevel)
                                                                                           // secLevel / minLevel are the SEC and MIN output levels

            rtc.setAlarm(9, 24, 7, 0);                                                     // Set the alarm, (month, day, hour, minute) → void
                                                                                           // compared with the time counter once per minute
            var alarm = rtc.getAlarm();                                                    // Read the alarm, () → Time
            rtc.setCompareDate(false);                                                     // Select date compare, (compareDate) → void
                                                                                           // false sets NODA: hours and minutes only, every day
            boolean alarmSet = rtc.alarmFlag();                                            // Read the alarm flag, () → boolean
                                                                                           // COMP; the COMP output is high while it is set
            rtc.clearAlarmFlag();                                                          // Clear the alarm flag, () → void
                                                                                           // control 0x60

            rtc.adjustTime();                                                              // Round to the nearest minute, () → void
                                                                                           // seconds < 30: −seconds, ≥ 30: carry into the minutes
            rtc.resetPrescaler();                                                          // Restart the seconds, () → void
                                                                                           // seconds count from 0, no minute carry
            rtc.setDay(29);                                                                // Write the days counter, (day 1–31) → void
                                                                                           // inserts 29 February in a leap year

            rtc.onInterrupt(f -> System.out.printf("alarm, flags=0x%02X%n", f));           // Subscribe to alarms, (callback) → void
                                                                                           // COMP rising edge, or 1 s polling without a pin
            boolean fired = rtc.pollInterrupt();                                           // Poll & clear COMP, () → boolean
            rtc.offInterrupt();                                                            // Unsubscribe, () → void

            System.out.println("time " + now + " power failed " + failed + " flags " + flags);
            System.out.println("alarm " + alarm + " comp " + alarmSet + " fired " + fired);
        }
    }
}
