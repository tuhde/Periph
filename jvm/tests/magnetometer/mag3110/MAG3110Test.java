///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-java:1.6.1

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.magnetometer.MAG3110Full;

public class MAG3110Test {

    static int passed = 0;
    static int failed = 0;

    static void checkTrue(String label, boolean condition) {
        if (condition) { System.out.println("PASS " + label); passed++; }
        else           { System.out.println("FAIL " + label); failed++; }
    }

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x0E").replaceFirst("^0[xX]", ""), 16);

        try (var connection = new I2CConnection(bus, addr)) {
            var sensor = new MAG3110Full(connection);
            sensor.init();
            checkTrue("who_am_i", sensor.whoAmI() == 0xC4);
            double[] f = sensor.readField();
            checkTrue("read_field", Math.abs(f[0]) <= 1000 && Math.abs(f[1]) <= 1000 && Math.abs(f[2]) <= 1000);
            double mag = Math.sqrt(f[0] * f[0] + f[1] * f[1] + f[2] * f[2]);
            checkTrue("field_magnitude", mag > 5 && mag < 200);
            checkTrue("read_raw", sensor.readRaw().length == 3);
            double h = sensor.heading();
            checkTrue("heading", h >= 0 && h < 360);
            double t = sensor.readTemperature();
            checkTrue("temperature", t >= -40 && t <= 125);
            sensor.setRate(10, 32);
            double[] r = sensor.getRate();
            checkTrue("rate", Math.abs(r[0] - 10) < 0.01 && r[1] == 32);
            checkTrue("rate_read", sensor.readField() != null);
            boolean threw = false;
            try { sensor.setRate(10, 48); } catch (IllegalArgumentException e) { threw = true; }
            checkTrue("rate_invalid", threw);
            sensor.setRate(80);
            sensor.setOffsets(100, -200, 300);
            int[] o = sensor.getOffsets();
            checkTrue("offsets", o[0] == 100 && o[1] == -200 && o[2] == 300);
            sensor.setOffsets(0, 0, 0);
            sensor.setRawMode(true);
            checkTrue("raw_mode", sensor.readField() != null);
            sensor.setRawMode(false);
            sensor.setFastRead(true);
            int[] fr = sensor.readRaw();
            checkTrue("fast_read", fr[0] % 256 == 0 && fr[1] % 256 == 0 && fr[2] % 256 == 0);
            sensor.setFastRead(false);
            sensor.trigger();
            checkTrue("trigger", (sensor.readStatus() & 0x08) == 0);
            sensor.active();
            sensor.sensorReset();
            checkTrue("sensor_reset", sensor.whoAmI() == 0xC4);
            sensor.pollInterrupt();
            checkTrue("poll_interrupt", true);
        }
        System.out.printf("===DONE: %d passed, %d failed===%n", passed, failed);
        System.exit(failed == 0 ? 0 : 1);
    }
}
