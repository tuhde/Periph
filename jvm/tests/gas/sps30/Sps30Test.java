///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.gas.Sps30Full;

public class Sps30Test {

    static int passed = 0;
    static int failed = 0;

    static void checkTrue(String label, boolean condition) {
        if (condition) { System.out.println("PASS " + label); passed++; }
        else           { System.out.println("FAIL " + label); failed++; }
    }

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x69").replaceFirst("^0[xX]", ""), 16);

        try (var connection = new I2CConnection(bus, addr)) {
            var sensor = new Sps30Full(connection);
            sensor.init();
            checkTrue("article_code", !sensor.articleCode().isEmpty());
            checkTrue("serial_number", !sensor.serialNumber().isEmpty());
            long interval = sensor.getCleaningInterval();
            checkTrue("get_cleaning_interval", interval >= 0);
            var m = sensor.read();
            checkTrue("read", m.pm1_0() >= 0 && m.pm10() <= 1000);
            checkTrue("read_order", m.pm1_0() <= m.pm2_5() && m.pm2_5() <= m.pm4_0() && m.pm4_0() <= m.pm10());
            var all = sensor.readAll();
            checkTrue("read_all", all.typicalSizeUm() >= 0 && all.typicalSizeUm() <= 10);
            var n = sensor.readNumberConcentration();
            checkTrue("read_number_concentration", n.nc0_5() >= 0 && n.nc0_5() <= n.nc1_0() && n.nc1_0() <= n.nc10() && n.nc10() <= 3000);
            checkTrue("data_ready_after_read", !sensor.dataReady());
            Thread.sleep(1500);
            checkTrue("data_ready", sensor.dataReady());
            checkTrue("read_word", sensor.readWord(0x0202).length == 2);
            sensor.stop();
            Thread.sleep(1500);
            checkTrue("stopped", !sensor.dataReady());
            sensor.writeCommand(0x0010, (byte) 0x03, (byte) 0x00);
            sensor.read();
            checkTrue("write_command", true);
            sensor.reset();
            sensor.start();
            sensor.read();
            checkTrue("reset_start", true);
            sensor.stop();
        }

        System.out.println("===DONE: " + passed + " passed, " + failed + " failed===");
        System.exit(failed == 0 ? 0 : 1);
    }
}
