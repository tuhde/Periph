///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-java:${periph.version:RELEASE}

import it.uhde.periph.connection.SPIConnection;
import it.uhde.periph.chips.comms.SX1272Full;

public class SX1272Test {

    static int passed = 0;
    static int failed = 0;

    static void checkTrue(String label, boolean condition) {
        if (condition) { System.out.println("PASS " + label); passed++; }
        else           { System.out.println("FAIL " + label); failed++; }
    }

    static void checkEq(String label, int got, int expected) {
        if (got == expected) { System.out.println("PASS " + label); passed++; }
        else { System.out.println("FAIL " + label + ": got " + got + ", expected " + expected); failed++; }
    }

    public static void main(String[] args) throws Exception {
        int bus   = Integer.parseInt(System.getenv().getOrDefault("SPI_BUS", "0"));
        int dev   = Integer.parseInt(System.getenv().getOrDefault("SPI_DEV", "0"));
        long freq = Long.parseLong(System.getenv().getOrDefault("SX1272_FREQ", "868000000"));

        try (var connection = new SPIConnection(bus, dev, 0, 5_000_000, 0, null)) {
            var radio = new SX1272Full(connection, freq, true);

            checkEq("version", radio.version(), 0x22);

            radio.configure(7, 125, 5, true, 0);
            checkTrue("configure accepted", true);
            checkTrue("time_on_air sf7", Math.abs(radio.timeOnAir(10) - 0.041216) < 1e-9);

            radio.setFrequency(868_500_000L);
            checkTrue("set_frequency accepted", true);
            boolean rejected = false;
            try { radio.setFrequency(100_000_000L); } catch (IllegalArgumentException e) { rejected = true; }
            checkTrue("set_frequency out of range rejected", rejected);

            radio.setTxPower(14, null);
            checkTrue("set_tx_power accepted", true);

            radio.standby();
            checkTrue("standby accepted", true);

            radio.send("test123".getBytes());
            checkTrue("send accepted", true);

            radio.receive(200);
            checkTrue("receive accepted", true);

            boolean cadOk = true;
            try { radio.channelActive(); } catch (java.io.IOException e) { cadOk = false; }
            checkTrue("cad completes", cadOk);

            radio.receiveContinuous();
            radio.readPacket();
            radio.stopReceive();
            checkTrue("continuous rx accepted", true);

            radio.sleep();
            checkTrue("sleep accepted", true);

            radio.standby();
            checkTrue("wake accepted", true);
        }

        System.out.printf("===DONE: %d passed, %d failed===%n", passed, failed);
        System.exit(failed == 0 ? 0 : 1);
    }
}
