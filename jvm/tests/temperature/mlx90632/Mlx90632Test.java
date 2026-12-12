///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.temperature.Mlx90632Full;
import it.uhde.periph.chips.temperature.Mlx90632Minimal;

// Hardware test: no EEPROM write and no extended-range switch.
public class Mlx90632Test {

    static int passed = 0;
    static int failed = 0;

    static void checkTrue(String label, boolean condition) {
        if (condition) { System.out.println("PASS " + label); passed++; }
        else           { System.out.println("FAIL " + label); failed++; }
    }

    static boolean threw(Class<? extends Exception> type, ThrowingRunnable r) {
        try { r.run(); return false; } catch (Exception e) { return type.isInstance(e); }
    }

    interface ThrowingRunnable { void run() throws Exception; }

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x3A").replaceFirst("^0[xX]", ""), 16);

        try (var connection = new I2CConnection(bus, addr, null, null, 2)) {
            var minimal = new Mlx90632Minimal(connection);
            minimal.init();
            double[] t = minimal.read();
            checkTrue("minimal_read", t[1] > -20 && t[1] < 85 && t[0] > -40 && t[0] < 200);

            var full = new Mlx90632Full(connection);
            full.init();
            int status = full.readRegister(0x3FFF);
            checkTrue("brown_out_set", (status & 0x0100) != 0);
            checkTrue("eeprom_idle", (status & 0x0200) == 0);
            int code = full.productCode();
            checkTrue("product_code", code != 0 && code != 0xFFFF);
            int[] id = full.chipId();
            checkTrue("chip_id", (id[0] | id[1] | id[2]) != 0);
            double o = full.readObject();
            checkTrue("read_object", o > -40 && o < 200);
            double a = full.readAmbient();
            checkTrue("read_ambient", a > -20 && a < 85);
            checkTrue("read_raw", full.readRaw().length == 6);
            int pos = full.cyclePosition();
            checkTrue("cycle_position", pos == 1 || pos == 2);
            full.clearNewData();
            checkTrue("new_data_cleared", !full.newData());
            Thread.sleep(2500);
            checkTrue("new_data_set", full.newData());

            full.setEmissivity(0.95);
            checkTrue("emissivity_set", Math.abs(full.getEmissivity() - 0.95) < 1e-9);
            full.setEmissivity(1.0);
            checkTrue("emissivity_range", threw(IllegalArgumentException.class, () -> full.setEmissivity(0.0)));

            full.setMode(Mlx90632Full.Mode.STEP);
            checkTrue("mode_step", (full.readRegister(0x3001) & 6) == 4);
            t = full.measureOnce();
            checkTrue("measure_once", t[0] > -40 && t[0] < 200 && t[1] > -20 && t[1] < 85);
            full.setMode(Mlx90632Full.Mode.CONTINUOUS);
            int control = full.readRegister(0x3001);
            checkTrue("mode_continuous", (control & 6) == 6);

            double rate = full.getRefreshRate();
            checkTrue("refresh_rate", rate >= 0.5 && rate <= 64);
            checkTrue("refresh_rate_guard", threw(IllegalStateException.class, () -> full.setRefreshRate(2.0, false)));
            checkTrue("write_register_eeprom", threw(IllegalArgumentException.class, () -> full.writeRegister(0x24D5, 0)));
            full.writeRegister(0x3001, control);
            checkTrue("write_register", full.readRegister(0x3001) == control);

            full.softReset();
            checkTrue("soft_reset_brown_out", (full.readRegister(0x3FFF) & 0x0100) != 0);
            a = full.readAmbient();
            checkTrue("after_reset", a > -20 && a < 85);
        }
        System.out.printf("===DONE: %d passed, %d failed===%n", passed, failed);
        System.exit(failed == 0 ? 0 : 1);
    }
}
