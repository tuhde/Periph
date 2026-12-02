///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-java:1.6.1

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.gas.Sgp40Full;

public class Sgp40Test {

    static int passed = 0;
    static int failed = 0;

    static void checkTrue(String label, boolean condition) {
        if (condition) { System.out.println("PASS " + label); passed++; }
        else           { System.out.println("FAIL " + label); failed++; }
    }

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x59").replaceFirst("^0[xX]", ""), 16);

        try (var connection = new I2CConnection(bus, addr)) {
            var sensor = new Sgp40Full(connection);
            sensor.init();
            long serial = sensor.serialNumber();
            checkTrue("serial_number", serial != 0 && serial < (1L << 48));
            checkTrue("self_test", sensor.selfTest());
            var r = sensor.read();
            checkTrue("read", r.vocRaw() > 0 && r.vocRaw() < 0xFFFF && r.vocIndex() == 0);
            Thread.sleep(1000);
            int raw = sensor.readRaw();
            checkTrue("read_raw", raw > 0 && raw < 0xFFFF);
            Thread.sleep(1000);
            raw = sensor.readRaw(45.0, 22.5);
            checkTrue("read_raw_compensated", raw > 0 && raw < 0xFFFF);
            Thread.sleep(1000);
            int index = sensor.readVocIndex();
            checkTrue("read_voc_index", index >= 0 && index <= 500);
            sensor.setCompensation(45.0, 22.5);
            Thread.sleep(1000);
            checkTrue("set_compensation", sensor.read().vocRaw() > 0);
            sensor.clearCompensation();
            sensor.resetAlgorithm();
            checkTrue("reset_algorithm", sensor.readVocIndex() == 0);
            Thread.sleep(1000);
            checkTrue("read_word", sensor.readWord(0x3682) == (int) (serial >> 32));
            sensor.writeCommand(0x260F, new byte[] {(byte) 0x80, 0x00, 0x66, 0x66});
            Thread.sleep(50);
            sensor.heaterOff();
            Thread.sleep(1000);
            raw = sensor.readRaw();
            checkTrue("after_heater_off", raw > 0 && raw < 0xFFFF);
        }

        System.out.println("===DONE: " + passed + " passed, " + failed + " failed===");
        System.exit(failed == 0 ? 0 : 1);
    }
}
