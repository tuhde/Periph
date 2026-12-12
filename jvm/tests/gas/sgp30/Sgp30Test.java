///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.gas.Sgp30Full;

public class Sgp30Test {

    static int passed = 0;
    static int failed = 0;

    static void checkTrue(String label, boolean condition) {
        if (condition) { System.out.println("PASS " + label); passed++; }
        else           { System.out.println("FAIL " + label); failed++; }
    }

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x58").replaceFirst("^0[xX]", ""), 16);

        try (var connection = new I2CConnection(bus, addr)) {
            var sensor = new Sgp30Full(connection);
            sensor.init();
            long serial = sensor.serialId();
            checkTrue("serial_id", serial != 0 && serial < (1L << 48));
            int features = sensor.featureSet();
            checkTrue("feature_set", (features & 0xF000) == 0);
            checkTrue("self_test", sensor.selfTest());
            sensor.initAirQuality();
            var r = sensor.read();
            checkTrue("read_init_phase", r.co2eqPpm() == 400 && r.tvocPpb() == 0);
            Thread.sleep(1000);
            int co2eq = sensor.readCo2eq();
            checkTrue("read_co2eq", co2eq >= 400 && co2eq <= 60000);
            Thread.sleep(1000);
            int tvoc = sensor.readTvoc();
            checkTrue("read_tvoc", tvoc >= 0 && tvoc <= 60000);
            var raw = sensor.readRaw();
            checkTrue("read_raw", raw.h2() > 0 && raw.h2() < 0xFFFF && raw.ethanol() > 0 && raw.ethanol() < 0xFFFF);
            var baseline = sensor.getBaseline();
            checkTrue("get_baseline", baseline != null);
            sensor.setBaseline(baseline.co2eq(), baseline.tvoc());
            checkTrue("set_baseline", sensor.read() != null);
            sensor.setHumidity(11.57);
            double ah = sensor.setHumidityFromRh(50.0, 25.0);
            checkTrue("set_humidity_from_rh", ah > 11 && ah < 12);
            checkTrue("read_word", sensor.readWord(0x202F) == features);
            sensor.writeCommand(0x2061, new byte[] {0x0B, (byte) 0x92});
            checkTrue("write_command", sensor.read() != null);
        }

        System.out.println("===DONE: " + passed + " passed, " + failed + " failed===");
        System.exit(failed == 0 ? 0 : 1);
    }
}
