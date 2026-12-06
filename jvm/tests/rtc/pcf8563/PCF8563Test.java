///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.rtc.PCF8563Minimal;
import it.uhde.periph.chips.rtc.PCF8563Full;

public class PCF8563Test {
    static int passed = 0, failed = 0;

    static void checkTrue(boolean cond, String label) {
        if (cond) { System.out.println("PASS " + label); passed++; }
        else      { System.out.println("FAIL " + label); failed++; }
    }

    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, PCF8563Minimal.DEFAULT_ADDRESS)) {
            var rtc = new PCF8563Minimal(connection);
            checkTrue(true, "construct_minimal");

            rtc.setDatetime(2026, 9, 23, 3, 14, 30, 0);
            var dt = rtc.getDatetime();
            checkTrue(dt.year() == 2026 && dt.month() == 9 && dt.day() == 23 && dt.weekday() == 3, "datetime_roundtrip_date");
            checkTrue(dt.hour() == 14 && (dt.minute() == 30 || dt.minute() == 31), "datetime_roundtrip_time");

            var full = new PCF8563Full(connection);
            checkTrue(full.clockValid(), "clock_valid_after_set_datetime");

            var alarm = new PCF8563Full.Alarm(15, 6, null, null);
            full.setAlarm(alarm);
            checkTrue(alarm.equals(full.getAlarm()), "alarm_roundtrip");
            full.disableAlarm();
            checkTrue(new PCF8563Full.Alarm(null, null, null, null).equals(full.getAlarm()), "alarm_disabled");
            full.clearAlarmFlag();
            checkTrue(!full.alarmFlag(), "alarm_flag_clear");

            // Countdown timer at 64 Hz from 64 counts expires after ~1 s.
            full.pollInterrupt();
            full.configureTimer(64, PCF8563Full.SourceClock.HZ_64);
            Thread.sleep(1500);
            checkTrue((full.pollInterrupt() & PCF8563Full.SOURCE_TIMER) != 0, "timer_fires");
            full.disableTimer();

            full.setCentury(1);
            checkTrue(full.getDatetime().month() == 9, "century_keeps_month");
            full.setCentury(0);
            full.setClockOutput(null);
        }

        System.out.printf("===DONE: %d passed, %d failed===%n", passed, failed);
        if (failed > 0) System.exit(1);
    }
}
