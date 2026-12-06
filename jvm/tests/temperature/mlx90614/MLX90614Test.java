///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.temperature.MLX90614Minimal;
import it.uhde.periph.chips.temperature.MLX90614Full;

import java.io.IOException;

/** Pi hardware test (I²C bus at 100 kHz or less). Sleep is not exercised: no wake pin. */
public class MLX90614Test {
    static int passed = 0, failed = 0;

    static void checkTrue(boolean cond, String label) {
        if (cond) { System.out.println("PASS " + label); passed++; }
        else      { System.out.println("FAIL " + label); failed++; }
    }

    interface Call { void run() throws Exception; }

    static void checkThrows(Class<? extends Exception> type, Call call, String label) {
        try {
            call.run();
            checkTrue(false, label);
        } catch (Exception e) {
            checkTrue(type.isInstance(e), label);
        }
    }

    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));
        int addr = Integer.decode(System.getenv().getOrDefault("I2C_ADDR", "0x5A"));

        try (var connection = new I2CConnection(bus, addr)) {
            var minimal = new MLX90614Minimal(connection, addr);
            var s = new MLX90614Full(connection, addr, null);
            Thread.sleep(300);

            double obj = minimal.readObjectTemperature();
            checkTrue(obj >= -70 && obj <= 380, "object_plausible");
            double amb = s.readAmbientTemperature();
            checkTrue(amb >= -40 && amb <= 125, "ambient_plausible");
            checkTrue(Math.abs(s.readRam(0x06) * 0.02 - 273.15 - amb) < 1.0, "ram_matches_ambient");
            s.readRawIr(1);
            checkTrue(true, "raw_ir_read");
            int flags = s.readFlags();
            checkTrue((flags & MLX90614Full.FLAG_INIT) != 0, "flags_init");
            checkTrue((flags & MLX90614Full.FLAG_EEBUSY) == 0, "flags_not_busy");
            checkTrue(s.getAddress() == addr, "address_matches");
            checkTrue(s.readId() != 0, "id_nonzero");
            int config = s.getConfig();
            checkTrue(config == s.readEeprom(0x05), "config_matches_eeprom");
            checkTrue(((config >> 8) & 7) >= 4, "fir_code_valid");
            if ((config & 0x40) != 0) {
                double t2 = s.readObject2Temperature();
                checkTrue(t2 >= -70 && t2 <= 380, "object2_plausible");
            } else {
                checkThrows(IOException.class, s::readObject2Temperature, "object2_single_zone");
            }
            double[] range = s.getRange();
            checkTrue(range[0] <= range[1], "range_ordered");

            double eps = s.getEmissivity();
            checkTrue(eps >= 0.1 && eps <= 1.0, "emissivity_range");
            int word = s.readEeprom(0x04);
            s.writeEeprom(0x04, word);
            checkTrue(s.readEeprom(0x04) == word, "emissivity_roundtrip");

            checkThrows(IllegalArgumentException.class, () -> s.writeEeprom(0x0F, 0), "write_eeprom_protected");
            checkThrows(IllegalArgumentException.class, () -> s.writeEeprom(0x1C, 0), "write_eeprom_id");
            checkThrows(IllegalArgumentException.class, () -> s.readRawIr(3), "raw_ir_channel");
            checkThrows(IOException.class, s::wake, "wake_without_pin");
        }
        System.out.println("===DONE: " + passed + " passed, " + failed + " failed===");
    }
}
