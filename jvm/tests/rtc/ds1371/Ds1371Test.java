///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0
import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.rtc.Ds1371Minimal;
import it.uhde.periph.chips.rtc.Ds1371Full;

import java.util.Arrays;

public class Ds1371Test {
    static int passed = 0, failed = 0;

    static void checkTrue(boolean cond, String label) {
        if (cond) { System.out.println("PASS " + label); passed++; }
        else      { System.out.println("FAIL " + label); failed++; }
    }

    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, Ds1371Minimal.DEFAULT_ADDRESS)) {
            var rtc = new Ds1371Minimal(connection);
            checkTrue(true, "construct_minimal");

            rtc.setSeconds(1798761600L);
            long seconds = rtc.getSeconds();
            checkTrue(seconds >= 1798761600L && seconds <= 1798761602L, "seconds_roundtrip");
            rtc.setDatetime(2027, 1, 1, 5, 12, 0, 0);
            var dt = rtc.getDatetime();
            checkTrue(dt.year() == 2027 && dt.month() == 1 && dt.day() == 1 && dt.weekday() == 5, "datetime_roundtrip_date");
            checkTrue(dt.hour() == 12 && dt.minute() == 0, "datetime_roundtrip_time");

            var full = new Ds1371Full(connection);
            checkTrue(!full.oscillatorStopped(), "oscillator_running_after_set");

            full.setSquareWave(1);
            checkTrue((full.getControl() & 0x0E) == 0x00, "square_wave_1hz");

            full.disableAlarm();
            full.writeRam(new byte[]{0x12, 0x34, 0x56});
            checkTrue(Arrays.equals(new byte[]{0x12, 0x34, 0x56}, full.readRam()), "ram_roundtrip");

            full.setAlarm(1, true);
            checkTrue((full.getControl() & 0x69) == 0x49, "alarm_control_bits");
            Thread.sleep(2200);
            checkTrue(full.alarmFlag(), "alarm_flag_set");
            full.clearAlarmFlag();
            full.disableInterrupt(Ds1371Full.SOURCE_ALARM);
            checkTrue(!full.alarmFlag(), "alarm_flag_cleared");
        }

        System.out.printf("===DONE: %d passed, %d failed===%n", passed, failed);
        System.exit(failed == 0 ? 0 : 1);
    }
}
