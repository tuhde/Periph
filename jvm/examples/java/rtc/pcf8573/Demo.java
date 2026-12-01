///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-java:1.6.1

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.rtc.PCF8573Full;
import it.uhde.periph.chips.rtc.PCF8573Minimal;

import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Minute alarm clock: checks whether the clock survived a power failure
 * (POWF) and sets it from the host time if not, prints the time every second
 * for 10 s, arms an alarm for the next full minute (hours and minutes only)
 * and reports it when COMP fires, then rounds the time with adjustTime and
 * restarts the seconds with resetPrescaler.
 */
public class Demo {
    static String fmt(PCF8573Minimal.Time t) {
        return String.format("%02d-%02d %02d:%02d", t.month(), t.day(), t.hour(), t.minute());
    }

    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, PCF8573Minimal.DEFAULT_ADDRESS)) {
            var rtc = new PCF8573Full(connection);                                         // Create PCF8573 Full driver, (connection) → PCF8573Full

            // --- Has the clock kept time? ---
            // POWF is latched after a power failure; the counters are undefined then.
            boolean failed = rtc.powerFailed();                                            // Read the power-fail flag, () → boolean
            System.out.println("power failed: " + failed);
            if (failed) {
                var n = LocalDateTime.now();
                rtc.setTime(n.getMonthValue(), n.getDayOfMonth(), n.getHour(), n.getMinute());  // Set the clock, (month, day, hour, minute) → void
                System.out.println("clock set from the host time, flags " + rtc.readFlags());  // Read the flags byte, () → Flags
            }

            // --- Show the time ---
            // The chip has no seconds register, so the minute changes without warning.
            for (int i = 0; i < 10; i++) {
                System.out.println(fmt(rtc.getTime()));                                    // Read the clock, () → Time
                Thread.sleep(1000);
            }

            // --- Alarm at the next full minute ---
            // With NODA set only hours and minutes are compared; COMP is set 4 ms
            // after the minute counter advances and stays set until cleared.
            var t = rtc.getTime();                                                         // Read the clock, () → Time
            int minute = (t.minute() + 1) % 60;
            int hour = minute == 0 ? (t.hour() + 1) % 24 : t.hour();
            rtc.clearAlarmFlag();                                                          // Clear the alarm flag, () → void
            rtc.setAlarm(t.month(), t.day(), hour, minute);                                // Set the alarm, (month, day, hour, minute) → void
            rtc.setCompareDate(false);                                                     // Select date compare, (compareDate) → void
            System.out.println("alarm set for " + fmt(rtc.getAlarm()));                    // Read the alarm, () → Time

            var fired = new AtomicBoolean(false);
            rtc.onInterrupt(f -> fired.set(true));                                         // Subscribe to alarms, (callback) → void
            long deadline = System.currentTimeMillis() + 65_000;
            while (!fired.get() && System.currentTimeMillis() < deadline) {
                if (rtc.pollInterrupt()) fired.set(true);                                  // Poll & clear COMP, () → boolean
                Thread.sleep(500);
            }
            rtc.offInterrupt();                                                            // Unsubscribe, () → void
            System.out.println(fired.get() ? "ALARM at " + fmt(rtc.getTime()) : "no alarm within 65 s");
            System.out.println("alarm flag now: " + rtc.alarmFlag());                      // Read the alarm flag, () → boolean
            rtc.clearAlarmFlag();                                                          // Clear the alarm flag, () → void

            // --- Trim the time ---
            // adjustTime rounds to the nearest minute; resetPrescaler restarts the
            // seconds at 0 (call it on a known second boundary).
            rtc.adjustTime();                                                              // Round to the nearest minute, () → void
            rtc.resetPrescaler();                                                          // Restart the seconds, () → void
            var after = rtc.getTime();                                                     // Read the clock, () → Time
            System.out.println("after adjust: " + fmt(after));

            // --- Leap day ---
            // There is no year register: in a leap year write 29 February yourself on
            // 28 February before midnight. Here only the current day is rewritten.
            rtc.setDay(after.day());                                                       // Write the days counter, (day 1–31) → void
            rtc.clearPowerFailed();                                                        // Clear the power-fail flag, () → void
            System.out.println("done");
        }
    }
}
