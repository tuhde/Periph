///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.0-SNAPSHOT
//DEPS it.uhde:periph-java:1.0-SNAPSHOT

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.gyroscope.FXAS21002CMinimal;
import it.uhde.periph.chips.gyroscope.FXAS21002CFull;

public class FXAS21002CTest {
    static int passed = 0, failed = 0;

    static void check(String label, boolean ok) {
        if (ok) { System.out.println("PASS " + label); passed++; }
        else { System.out.println("FAIL " + label); failed++; }
    }

    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x20").replaceFirst("^0[xX]", ""), 16);

        System.out.println("=== FXAS21002C JVM Hardware Test ===");
        try (var conn = new I2CConnection(bus, addr)) {
            FXAS21002CMinimal minimal = new FXAS21002CMinimal(conn);
            check("Minimal init", true);
            double[] w0 = minimal.gyro();
            check("gyro() returns 3 values", w0.length == 3);
            System.out.printf("  Initial reading: x=%.3f y=%.3f z=%.3f rad/s%n", w0[0], w0[1], w0[2]);

            FXAS21002CFull gyro = new FXAS21002CFull(conn);
            check("Full init", true);
            check("whoAmI() == 0xD7", gyro.whoAmI() == 0xD7);

            gyro.configure(200, 500, 0, false);
            check("configure()", true);
            double[] dps = gyro.gyroDps();
            check("gyroDps() stationary within 20 dps",
                    Math.abs(dps[0]) < 20 && Math.abs(dps[1]) < 20 && Math.abs(dps[2]) < 20);
            check("gyroRaw() returns 3 values", gyro.gyroRaw().length == 3);
            int temp = gyro.temperature();
            check("temperature() plausible", temp > -40 && temp < 100);
            Thread.sleep(20);
            check("dataReady()", gyro.dataReady());
            check("readStatus() readable", gyro.readStatus() >= 0);

            gyro.setHighPass(true, 1);
            gyro.setHighPass(false, 0);
            check("setHighPass()", true);

            gyro.setFifo(FXAS21002CFull.FIFO_CIRCULAR, 10);
            Thread.sleep(100);
            check("fifoCount() > 0", gyro.fifoCount() > 0);
            check("readFifo() returns samples", !gyro.readFifo().isEmpty());
            gyro.setFifo(FXAS21002CFull.FIFO_OFF, 0);

            gyro.setRateThreshold(100.0, "xyz", 5, true, false);
            check("setRateThreshold()", true);
            gyro.readRateThreshold();
            check("readRateThreshold()", true);

            gyro.setInterruptPin(false, false);
            gyro.enableInterrupt(FXAS21002CFull.SOURCE_DATA_READY, 1);
            gyro.disableInterrupt(FXAS21002CFull.SOURCE_DATA_READY);
            check("interrupt enable/disable", true);
            check("pollInterrupt() readable", gyro.pollInterrupt() >= 0);

            int[] st = gyro.selfTest();
            boolean stOk = true;
            for (int d : st) stOk &= Math.abs(d) >= 7000 && Math.abs(d) <= 25000;
            check("selfTest() deltas in 7000-25000", stOk);

            gyro.setMode(FXAS21002CFull.MODE_STANDBY);
            gyro.setMode(FXAS21002CFull.MODE_ACTIVE);
            check("setMode()", true);

            gyro.reset();
            check("reset()", true);
            gyro.setMode(FXAS21002CFull.MODE_ACTIVE);
            check("gyro() after reset", gyro.gyro().length == 3);
        } catch (Exception e) {
            System.out.println("FAIL: Hardware test error: " + e.getMessage());
            failed++;
        }
        System.out.printf("%n=== DONE: %d passed, %d failed ===%n", passed, failed);
        System.exit(failed == 0 ? 0 : 1);
    }
}
