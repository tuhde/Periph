///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-java:1.6.1

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.temperature.TMP007Minimal;
import it.uhde.periph.chips.temperature.TMP007Full;

public class TMP007Test {
    static int passed = 0, failed = 0;

    static void checkTrue(boolean cond, String label) {
        if (cond) { System.out.println("PASS " + label); passed++; }
        else      { System.out.println("FAIL " + label); failed++; }
    }

    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));
        int addr = Integer.decode(System.getenv().getOrDefault("I2C_ADDR", "0x40"));

        try (var connection = new I2CConnection(bus, addr)) {
            var minimal = new TMP007Minimal(connection);
            var s = new TMP007Full(connection);

            checkTrue(s.deviceId() == 0x0078, "device_id");
            double obj = minimal.objectTemperature();
            double die = minimal.dieTemperature();
            checkTrue(obj >= -40 && obj <= 125, "object_temperature_plausible");
            checkTrue(die >= -40 && die <= 125, "die_temperature_plausible");
            checkTrue(Math.abs(s.objectTemperatureRaw() * 0.03125 - obj) < 2.0, "raw_matches_temperature");
            checkTrue(s.dataValid(), "data_valid");
            double v = s.sensorVoltage();
            checkTrue(v > -5.12e-3 && v < 5.12e-3, "sensor_voltage_range");

            s.setConversionRate(0);
            checkTrue(s.conversionTime() == 0.26, "conversion_time_fast");
            Thread.sleep(600);
            checkTrue(s.dataReady(), "data_ready_after_conversion");
            boolean rejected = false;
            try { s.setConversionRate(8); } catch (IllegalArgumentException e) { rejected = true; }
            checkTrue(rejected, "conversion_rate_8_rejected");
            s.setConversionRate(2);
            checkTrue(s.conversionTime() == 1.01, "conversion_time_default");
            s.setTransientCorrection(false);
            s.setTransientCorrection(true);

            s.setObjectLimits(20.0, 40.5);
            var ol = s.getObjectLimits();
            checkTrue(ol[0] == 20.0 && ol[1] == 40.5, "object_limits_roundtrip");
            s.setDieLimits(-10.0, 85.0);
            var dl = s.getDieLimits();
            checkTrue(dl[0] == -10.0 && dl[1] == 85.0, "die_limits_roundtrip");
            s.setAlertMode(true);
            s.setAlertMode(false);

            var co = s.getCoefficients();
            checkTrue(co.get("S0") > 4.0e-14 && co.get("S0") < 5.0e-14, "coefficients_default_s0");

            s.enableInterrupt(TMP007Full.SOURCE_CONVERSION_READY);
            Thread.sleep(1200);
            checkTrue((s.pollInterrupt() & TMP007Full.SOURCE_CONVERSION_READY) != 0, "conversion_ready_flag");
            s.disableInterrupt(TMP007Full.SOURCE_CONVERSION_READY);

            s.powerDown();
            s.powerUp();
            s.reset();
            checkTrue(s.deviceId() == 0x0078, "reset_restores_id");
            double after = s.objectTemperature();
            checkTrue(after >= -40 && after <= 125, "temperature_after_reset");
        }

        System.out.println("===DONE: " + passed + " passed, " + failed + " failed===");
        System.exit(failed == 0 ? 0 : 1);
    }
}
