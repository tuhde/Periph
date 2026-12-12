///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.temperature.STDS75Minimal;
import it.uhde.periph.chips.temperature.STDS75Full;

public class STDS75Test {
    static int passed = 0, failed = 0;

    static void checkTrue(boolean cond, String label) {
        if (cond) { System.out.println("PASS " + label); passed++; }
        else      { System.out.println("FAIL " + label); failed++; }
    }

    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));
        int addr = Integer.decode(System.getenv().getOrDefault("I2C_ADDR", "0x48"));

        try (var connection = new I2CConnection(bus, addr)) {
            var minimal = new STDS75Minimal(connection);
            var s = new STDS75Full(connection);
            s.writeConfig(0x00);
            Thread.sleep(150);
            double t = minimal.readTemperature();
            checkTrue(t >= -40 && t <= 125, "temperature_plausible");
            checkTrue(Math.abs(s.readRaw() / 256.0 - t) < 1.0, "raw_matches_temperature");
            checkTrue(s.readConfig() == 0x00, "default_config");
            checkTrue(s.getTos() == 80.0 && s.getThys() == 75.0, "default_limits");

            s.setTos(40.5);
            checkTrue(s.getTos() == 40.5, "tos_roundtrip");
            s.setThys(-10.5);
            checkTrue(s.getThys() == -10.5, "thys_roundtrip");
            s.setTos(80.0);
            s.setThys(75.0);

            s.setResolution(12);
            checkTrue(s.getResolution() == 12 && s.conversionTime() == 1.2, "resolution");
            s.setResolution(9);
            s.setFaultTolerance(4);
            checkTrue(((s.readConfig() >> 3) & 3) == 2, "fault_tolerance");
            s.setFaultTolerance(1);
            s.setPolarity(true);
            checkTrue((s.readConfig() & 0x04) != 0, "polarity");
            s.setPolarity(false);
            s.setThermostatMode(true);
            checkTrue((s.readConfig() & 0x02) != 0, "thermostat_mode");
            s.setThermostatMode(false);
            checkTrue(s.readConfig() == 0x00, "config_restored");

            s.shutdown();
            checkTrue(s.isShutdown(), "shutdown");
            s.wake();
            checkTrue(!s.isShutdown(), "wake");
            Thread.sleep(150);

            // TOS below ambient makes the alert model active; restoring the defaults clears it.
            s.setThys(t - 21.0);
            s.setTos(t - 20.0);
            checkTrue(s.pollInterrupt(), "poll_interrupt_active");
            s.setTos(80.0);
            s.setThys(75.0);
            checkTrue(!s.pollInterrupt(), "poll_interrupt_clear");
        }

        System.out.println("===DONE: " + passed + " passed, " + failed + " failed===");
        System.exit(failed == 0 ? 0 : 1);
    }
}
