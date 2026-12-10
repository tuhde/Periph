///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.imu.LSM6DSLFull;

public class LSM6DSLTest {

    static int passed = 0;
    static int failed = 0;

    static void checkTrue(String label, boolean condition) {
        if (condition) { System.out.println("PASS " + label); passed++; }
        else           { System.out.println("FAIL " + label); failed++; }
    }

    static double norm(double[] v) {
        return Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]);
    }

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x6A").replaceFirst("^0[xX]", ""), 16);

        try (var connection = new I2CConnection(bus, addr)) {
            var imu = new LSM6DSLFull(connection);   // WHO_AM_I is checked during construction

            double[] a = imu.accel();
            checkTrue("gravity magnitude", norm(a) > 7.0 && norm(a) < 12.6);
            double[] g = imu.gyro();
            checkTrue("gyro finite", Math.abs(g[0]) < 10.0 && Math.abs(g[1]) < 10.0 && Math.abs(g[2]) < 10.0);

            var sample = imu.readAll();
            checkTrue("read_all temp range", sample.tempC > -40.0 && sample.tempC < 85.0);
            checkTrue("temperature matches", Math.abs(imu.temperature() - sample.tempC) < 5.0);

            int[] ra = imu.accelRaw();
            double rawMag = Math.sqrt((double) ra[0] * ra[0] + (double) ra[1] * ra[1] + (double) ra[2] * ra[2]);
            checkTrue("accel_raw gravity", rawMag > 8000.0 && rawMag < 24000.0);
            imu.gyroRaw();
            imu.dataReady();

            imu.enableTimestamp(true, false);
            int ts1 = imu.timestamp();
            Thread.sleep(200);
            checkTrue("timestamp advances", imu.timestamp() != ts1);

            imu.configureAccel(1, 5, false);
            imu.configureGyro(2, 5, false);
            Thread.sleep(200);
            checkTrue("accel after reconfig", norm(imu.accel()) > 7.0 && norm(imu.accel()) < 12.6);
            imu.configureAccel(0, 4, false);
            imu.configureGyro(1, 4, false);
            imu.configureGyroFilters(true, 1, false, 0);
            imu.configureAccelFilters(false, false, false, 0, false, false);
            Thread.sleep(200);

            imu.configureFifo(6, 4, 1, 1, 30, false, false);
            Thread.sleep(300);
            checkTrue("fifo_count non-zero", imu.fifoCount() > 0);
            byte[] data = imu.readFifo(-1);
            checkTrue("read_fifo returns whole words", data.length > 0 && data.length % 2 == 0);
            imu.resetFifo();
            imu.configureFifo(0, 4, 1, 1, 0, false, false);

            imu.configureWakeUp(0.5, 0, true);
            imu.configureFreeFall(312, 3);
            imu.configureTap(1.0, 0x07, 1, 1, 3, true);
            imu.configureOrientation(80, false);
            imu.orientation();
            imu.enablePedometer(true);
            imu.stepCount();
            imu.resetStepCount();
            imu.enablePedometer(false);
            imu.enableBasicInterrupts(false);
            Thread.sleep(100);

            int status = imu.pollInterrupt();
            checkTrue("poll_interrupt range", status >= 0 && status <= 0xFFFF);

            checkTrue("self_test_accel", imu.selfTestAccel().passed);
            checkTrue("self_test_gyro", imu.selfTestGyro().passed);
            imu.reset();
        }

        System.out.printf("===DONE: %d passed, %d failed===%n", passed, failed);
        System.exit(failed == 0 ? 0 : 1);
    }
}
