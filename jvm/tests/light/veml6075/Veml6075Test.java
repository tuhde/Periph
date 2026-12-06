///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.light.Veml6075Full;
import it.uhde.periph.chips.light.Veml6075Minimal;

public class Veml6075Test {
    static int passed = 0, failed = 0;

    static void checkTrue(boolean cond, String label) {
        if (cond) { System.out.println("PASS " + label); passed++; }
        else      { System.out.println("FAIL " + label); failed++; }
    }

    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));
        int addr = Integer.decode(System.getenv().getOrDefault("I2C_ADDR", "0x10"));

        try (var connection = new I2CConnection(bus, addr)) {
            var sensor = new Veml6075Minimal(connection);
            checkTrue(true, "construct_minimal");
            var r = sensor.read();
            checkTrue(r.uva() >= 0 && r.uva() <= 65535, "read_uva_range");
            checkTrue(r.uvb() >= 0 && r.uvb() <= 65535, "read_uvb_range");
            checkTrue(!Double.isNaN(r.uvIndex()), "read_uv_index");

            var full = new Veml6075Full(connection);
            checkTrue((full.deviceId() & 0x0FFF) == 0x0026, "device_id");
            checkTrue(full.readAll().uvcomp1() <= 65535, "read_all");
            checkTrue(full.readComp().length == 2, "read_comp");
            checkTrue(full.readUvaIrradiance() >= 0 && full.readUvbIrradiance() >= 0, "irradiance");
            full.setIntegrationTime(200);
            checkTrue(full.getIntegrationTime() == 200, "integration_roundtrip");
            full.setIntegrationTime(100);
            full.setHighDynamic(true);
            full.setHighDynamic(false);
            checkTrue(full.getIntegrationTime() == 100, "integration_kept");
            full.shutdown();
            full.powerOn();
            Thread.sleep(150);
            checkTrue(full.readUva() <= 65535, "power_on_reads");
            full.setActiveForce(true);
            checkTrue(full.trigger().uva() <= 65535, "trigger");
            full.setActiveForce(false);
        }

        System.out.println("===DONE: " + passed + " passed, " + failed + " failed===");
        System.exit(failed == 0 ? 0 : 1);
    }
}
