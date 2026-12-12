///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.light.Tsl2591Full;
import it.uhde.periph.chips.light.Tsl2591Minimal;

public class Tsl2591Test {
    static int passed = 0, failed = 0;

    static void checkTrue(boolean cond, String label) {
        if (cond) { System.out.println("PASS " + label); passed++; }
        else      { System.out.println("FAIL " + label); failed++; }
    }

    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));
        int addr = Integer.decode(System.getenv().getOrDefault("I2C_ADDR", "0x29"));

        try (var connection = new I2CConnection(bus, addr)) {
            var sensor = new Tsl2591Minimal(connection);
            checkTrue(true, "construct_minimal");
            try {
                double lx = sensor.read();
                checkTrue(lx >= 0.0 && lx <= 100000.0, "read_lux_in_range");
            } catch (Tsl2591Minimal.SaturatedException e) {
                checkTrue(true, "read_lux_in_range");
            }

            var full = new Tsl2591Full(connection);
            checkTrue(full.deviceId() == 0x50, "device_id");
            checkTrue(full.dataValid(), "data_valid");
            int[] ch = full.readRaw();
            checkTrue(ch[0] >= 0 && ch[0] <= 65535 && ch[1] >= 0 && ch[1] <= 65535, "read_raw_ranges");
            full.setGain(Tsl2591Minimal.GAIN_LOW);
            full.setIntegrationTime(Tsl2591Minimal.ATIME_200MS);
            checkTrue(full.getGain() == Tsl2591Minimal.GAIN_LOW && full.getIntegrationTime() == 1, "gain_integration_roundtrip");
            checkTrue(Math.abs(full.integrationTime() - 0.2) < 1e-9, "integration_time_s");
            full.setIntegrationTime(Tsl2591Minimal.ATIME_100MS);
            int gain = full.autoGain();
            checkTrue(gain >= Tsl2591Minimal.GAIN_LOW && gain <= Tsl2591Minimal.GAIN_MAX, "auto_gain_valid");
            full.setThresholds(0, 65535);
            full.setThresholds(0, 65535, true);
            full.setPersistence(3);
            full.forceInterrupt();
            checkTrue(full.status().aint, "force_interrupt_status");
            full.clearInterrupt(false, true);
            var st = full.status();
            checkTrue(!st.aint && !st.npintr, "clear_interrupt_status");
            checkTrue(full.pollInterrupt() == 0, "poll_interrupt_none");
            full.disable();
            full.enable();
            checkTrue(full.readRaw()[0] >= 0, "enable_reads");
            full.reset();
            checkTrue(full.getGain() == Tsl2591Minimal.GAIN_MEDIUM && full.dataValid(), "reset_defaults");
        }

        System.out.println("===DONE: " + passed + " passed, " + failed + " failed===");
        System.exit(failed == 0 ? 0 : 1);
    }
}
