///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.0
//DEPS it.uhde:periph-java:1.6.0

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.light.Vcnl4200Full;
import it.uhde.periph.chips.light.Vcnl4200Minimal;

import java.util.Arrays;

public class Vcnl4200Test {
    static int passed = 0, failed = 0;

    static void checkTrue(boolean cond, String label) {
        if (cond) { System.out.println("PASS " + label); passed++; }
        else      { System.out.println("FAIL " + label); failed++; }
    }

    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));
        int addr = Integer.decode(System.getenv().getOrDefault("I2C_ADDR", "0x51"));

        try (var connection = new I2CConnection(bus, addr)) {
            var sensor = new Vcnl4200Minimal(connection);
            checkTrue(true, "construct_minimal");
            int prox = sensor.readProximity();
            checkTrue(prox >= 0 && prox <= 65535, "read_proximity_range");
            double lx = sensor.readLux();
            checkTrue(lx >= 0.0 && lx <= 1573.0, "read_lux_range");

            var full = new Vcnl4200Full(connection);
            checkTrue((full.deviceId() & 0xF0FF) == 0x1058, "device_id");
            checkTrue(full.readAls() <= 65535, "read_als_range");
            full.setAlsInterruptChannel(false);
            checkTrue(full.readWhite() <= 65535, "read_white_range");
            full.setAlsIntegrationTime(100);
            checkTrue(full.getAlsIntegrationTime() == 100, "als_integration_roundtrip");
            full.setAlsIntegrationTime(50);
            full.setAlsPersistence(2);
            full.setAlsThresholds(100, 20000);
            checkTrue(Arrays.equals(full.getAlsThresholds(), new int[]{100, 20000}), "als_thresholds_roundtrip");
            full.setPsResolution(16);
            full.setPsDuty(160);
            full.setPsIntegrationTime(1);
            full.setPsPersistence(2);
            full.setPsMultiPulse(1);
            full.setLedCurrent(50);
            full.setPsThresholds(300, 1000);
            checkTrue(Arrays.equals(full.getPsThresholds(), new int[]{300, 1000}), "ps_thresholds_roundtrip");
            full.setPsCancellation(0);
            full.setPsSunlight(false);
            full.setPsSmartPersistence(false);
            full.setPsActiveForce(true);
            checkTrue(full.triggerPs() <= 65535, "trigger_ps_range");
            full.setPsActiveForce(false);
            full.setPsLogicOutput(true);
            full.setPsLogicOutput(false);
            full.enableInterrupt(Vcnl4200Minimal.SOURCE_PS_CLOSE | Vcnl4200Minimal.SOURCE_ALS_HIGH);
            full.pollInterrupt();
            checkTrue(full.status() <= 0xFF, "status_range");
            full.disableInterrupt(Vcnl4200Minimal.SOURCE_PS_CLOSE | Vcnl4200Minimal.SOURCE_ALS_HIGH);
            full.psDisable();
            full.alsDisable();
            full.psEnable();
            full.alsEnable();
            Thread.sleep(200);
            checkTrue(full.readProximity() >= 0, "enable_reads");
        }

        System.out.println("===DONE: " + passed + " passed, " + failed + " failed===");
        System.exit(failed == 0 ? 0 : 1);
    }
}
