///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.light.Veml6070Full;

public class Veml6070Test {

    static int passed = 0;
    static int failed = 0;

    static void checkTrue(String label, boolean condition) {
        if (condition) { System.out.println("PASS " + label); passed++; }
        else           { System.out.println("FAIL " + label); failed++; }
    }

    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, 0x38);
             var connectionMsb = new I2CConnection(bus, 0x39);
             var ara = new I2CConnection(bus, 0x18)) {
            var sensor = new Veml6070Full(connection, connectionMsb, ara);

            sensor.init();
            checkTrue("init_command", sensor.command() == 0x06);
            checkTrue("integration_time_default", sensor.getIntegrationTime() == 1.0);
            checkTrue("refresh_time_300k", Math.abs(sensor.refreshTime(300) - 0.125) < 1e-9);
            Thread.sleep(250);
            int uva = sensor.readUva();
            checkTrue("read_uva_range", uva >= 0 && uva <= 65535);
            double e = sensor.readIrradiance(300);
            checkTrue("read_irradiance_range", e >= 0 && e <= 2000);
            for (double f : new double[]{0.5, 2, 4, 1}) {
                sensor.setIntegrationTime(f);
                checkTrue("integration_time_" + f, sensor.getIntegrationTime() == f);
            }
            Thread.sleep(250);
            uva = sensor.readUva();
            checkTrue("read_uva_after_it", uva >= 0 && uva <= 65535);
            sensor.shutdown();
            checkTrue("shutdown_bit", (sensor.command() & 0x01) == 0x01);
            sensor.wake();
            checkTrue("wake_bit", sensor.command() == 0x06);
            sensor.setAck(true, 145);
            checkTrue("set_ack_145", sensor.command() == 0x36);
            sensor.disableInterrupt();
            checkTrue("disable_interrupt", sensor.command() == 0x16);
            sensor.enableInterrupt(102);
            checkTrue("enable_interrupt_102", sensor.command() == 0x26);
            int p = sensor.pollInterrupt();
            checkTrue("poll_interrupt_value", p == 0 || p == 1);
            sensor.disableInterrupt();
            checkTrue("poll_interrupt_released", sensor.pollInterrupt() == 0);
            Thread.sleep(250);
            uva = sensor.readUva();
            checkTrue("read_uva_final", uva >= 0 && uva <= 65535);
        }

        System.out.println("===DONE: " + passed + " passed, " + failed + " failed===");
        System.exit(failed == 0 ? 0 : 1);
    }
}
