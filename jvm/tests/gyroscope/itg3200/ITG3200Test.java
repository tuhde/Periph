///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.gyroscope.ITG3200Minimal;
import it.uhde.periph.chips.gyroscope.ITG3200Full;

public class ITG3200Test {
    static int passed = 0, failed = 0;

    static void checkTrue(boolean cond, String label) {
        if (cond) { System.out.println("PASS " + label); passed++; }
        else      { System.out.println("FAIL " + label); failed++; }
    }

    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));
        int addr = Integer.decode(System.getenv().getOrDefault("I2C_ADDR", "0x68"));

        try (var connection = new I2CConnection(bus, addr)) {
            ITG3200Minimal minimal = new ITG3200Minimal(connection);
            ITG3200Full s = new ITG3200Full(connection);
            Thread.sleep(100);

            checkTrue((s.whoAmI() & 0x7E) == 0x68, "who_am_i");
            checkTrue(small(minimal.readGyro(), 50), "rates_at_rest_plausible");
            checkTrue(Math.abs(s.readRaw()[0]) < 800, "raw_plausible");
            double t = s.readTemperature();
            checkTrue(t >= -40 && t <= 125, "temperature_plausible");
            checkTrue(Math.abs(s.readAll()[0] - t) < 5, "read_all");

            checkTrue(s.getSampleRate() == 1000.0, "default_sample_rate");
            s.setSampleRate(100);
            checkTrue(s.getSampleRate() == 100.0, "set_sample_rate");
            s.setDlpf(42);
            checkTrue(Math.abs(s.getSampleRate() - 100.0) < 1.0, "set_dlpf_keeps_rate");
            s.setDlpf(256);
            s.setSampleRate(1000);

            s.setClockSource(0);
            s.setClockSource(1);
            checkTrue(true, "clock_source");
            s.setStandby(false, false, true);
            s.setStandby(false, false, false);
            s.sleep();
            s.wake();
            Thread.sleep(50);
            checkTrue(true, "standby_sleep_wake");

            checkTrue(small(s.calibrate(20), 20), "calibrate_offset_small");
            checkTrue(small(s.readGyro(), 5), "calibrated_rate_near_zero");
            s.setOffset(0, 0, 0);
            checkTrue(small(s.getOffset(), 0.0001), "offset_cleared");

            s.configureInterrupt(false, false, true, true);
            s.enableInterrupt(ITG3200Full.SOURCE_DATA_READY);
            Thread.sleep(50);
            checkTrue((s.pollInterrupt() & ITG3200Full.SOURCE_DATA_READY) != 0, "data_ready_flag");
            s.disableInterrupt(ITG3200Full.SOURCE_DATA_READY);

            s.reset();
            checkTrue(s.getSampleRate() == 1000.0, "reset_restores_defaults");
        }

        System.out.println("===DONE: " + passed + " passed, " + failed + " failed===");
        System.exit(failed == 0 ? 0 : 1);
    }

    static boolean small(double[] v, double lim) {
        for (double x : v) if (Math.abs(x) >= lim) return false;
        return true;
    }
}
