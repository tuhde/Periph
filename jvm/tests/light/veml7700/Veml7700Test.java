///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.light.Veml7700Full;
import it.uhde.periph.chips.light.Veml7700Minimal;

public class Veml7700Test {
    static int passed = 0, failed = 0;

    static void checkTrue(boolean cond, String label) {
        if (cond) { System.out.println("PASS " + label); passed++; }
        else      { System.out.println("FAIL " + label); failed++; }
    }

    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));
        int addr = Integer.decode(System.getenv().getOrDefault("I2C_ADDR", "0x10"));

        try (var connection = new I2CConnection(bus, addr)) {
            var sensor = new Veml7700Minimal(connection);
            checkTrue(true, "construct_minimal");
            double lux = sensor.readLux();
            checkTrue(lux >= 0 && lux <= 4405, "read_lux_range");

            var full = new Veml7700Full(connection);
            checkTrue((full.readId() & 0xFF) == 0x81, "read_id");
            checkTrue(full.readRaw() <= 65535, "read_raw");
            checkTrue(full.readWhite() <= 65535, "read_white");
            checkTrue(Math.abs(full.resolution() - 0.0672) < 1e-9, "resolution_default");
            full.setGain(2);
            checkTrue(full.getGain() == 2, "gain_roundtrip");
            full.setIntegrationTime(200);
            checkTrue(full.getIntegrationTime() == 200, "integration_roundtrip");
            checkTrue(Math.abs(full.resolution() - 0.0168) < 1e-9, "resolution_changed");
            full.setGain(1);
            full.setIntegrationTime(100);
            full.setPersistence(4);
            full.setThresholds(100, 20000);
            checkTrue(full.getThresholds().equals(new Veml7700Full.Thresholds(100, 20000)), "thresholds_roundtrip");
            full.enableThresholdFlags(true);
            checkTrue((full.readInterruptFlags() & ~0xC000) == 0, "interrupt_flags_mask");
            full.enableThresholdFlags(false);
            full.setPersistence(1);
            full.setPowerSaving(1);
            full.setPowerSaving(1, false);
            full.shutdown();
            full.wake();
            checkTrue(full.readRaw() <= 65535, "shutdown_wake");
            double autoLux = full.autoRange();
            int raw = full.readRaw();
            boolean atLimit = (full.getGain() == 0.125 && full.getIntegrationTime() == 25)
                    || (full.getGain() == 2 && full.getIntegrationTime() == 800);
            checkTrue(autoLux >= 0, "auto_range_lux");
            checkTrue((raw >= 1000 && raw <= 30000) || atLimit, "auto_range_window");
        }

        System.out.println("===DONE: " + passed + " passed, " + failed + " failed===");
        System.exit(failed == 0 ? 0 : 1);
    }
}
