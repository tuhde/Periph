///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-java:1.6.1

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.magnetometer.AK8975Full;

public class AK8975Test {

    static int passed = 0;
    static int failed = 0;

    static void checkTrue(String label, boolean condition) {
        if (condition) { System.out.println("PASS " + label); passed++; }
        else           { System.out.println("FAIL " + label); failed++; }
    }

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x0C").replaceFirst("^0[xX]", ""), 16);

        try (var connection = new I2CConnection(bus, addr)) {
            var sensor = new AK8975Full(connection);
            sensor.init();
            checkTrue("who_am_i", sensor.whoAmI() == 0x48);
            int[] asa = sensor.readSensitivity();
            checkTrue("sensitivity", asa[0] > 0 && asa[1] > 0 && asa[2] > 0);
            double[] f = sensor.readField();
            checkTrue("read_field", Math.abs(f[0]) < 1300 && Math.abs(f[1]) < 1300 && Math.abs(f[2]) < 1300);
            double mag = Math.sqrt(f[0] * f[0] + f[1] * f[1] + f[2] * f[2]);
            checkTrue("field_magnitude", mag > 5 && mag < 200);
            int[] raw = sensor.readRaw();
            checkTrue("read_raw", raw[0] >= -4096 && raw[0] <= 4095);
            double h = sensor.heading(0.0);
            checkTrue("heading", h >= 0 && h < 360);
            checkTrue("self_test", sensor.selfTest()[0] == 1.0);
            sensor.setOffset(1, 2, 3);
            double[] o = sensor.getOffset();
            checkTrue("offset", o[0] == 1 && o[1] == 2 && o[2] == 3);
            sensor.setOffset(0, 0, 0);
            sensor.readStatus();
            checkTrue("status_cleared", !sensor.readStatus()[0]);
            sensor.powerDown();
            checkTrue("power_down", sensor.readField() != null);
        }
        System.out.printf("===DONE: %d passed, %d failed===%n", passed, failed);
        System.exit(failed == 0 ? 0 : 1);
    }
}
