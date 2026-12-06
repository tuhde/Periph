///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.0-SNAPSHOT
//DEPS it.uhde:periph-java:1.0-SNAPSHOT

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.gyroscope.FXAS21002CFull;

public class Demo {
    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));
        try (var conn = new I2CConnection(bus, 0x20)) {
            var gyro = new FXAS21002CFull(conn);                       // Create FXAS21002C driver, (connection)

            // --- Configure for a yaw integrator at 200 Hz, ±500 dps ---
            // 200 Hz gives a 5 ms integration step; ±500 dps leaves headroom for brisk
            // hand rotation; LPF code 0 keeps the widest bandwidth.
            gyro.configure(200, 500, 0, false);                        // Configure ADC, (odr Hz, fullScale dps, bandwidth 0-2, doubleRange) → void

            // --- Calibrate the zero-rate offset (keep the device still) ---
            // Averaging 200 samples (1 s) gives the per-axis bias to subtract later.
            System.out.println("Calibrating, keep the device stationary...");
            double[] sum = new double[3];
            for (int i = 0; i < 200; i++) {
                while (!gyro.dataReady()) { }                          // Check data ready, () → boolean
                double[] w = gyro.gyro();                              // Read angular rate, () → [x, y, z] rad/s
                for (int k = 0; k < 3; k++) sum[k] += w[k];
            }
            double offZ = sum[2] / 200;
            System.out.printf("offsets: x=%.5f y=%.5f z=%.5f rad/s%n", sum[0] / 200, sum[1] / 200, offZ);

            // --- Integrate yaw for 10 s, flag shakes ---
            // Accumulate the offset-corrected z rate over the measured step time and print
            // the angle once per second. A vector magnitude above 3 rad/s prints SHAKE.
            double yaw = 0.0;
            long last = System.nanoTime();
            long nextPrint = last + 1_000_000_000L;
            long end = last + 10_000_000_000L;
            while (last < end) {
                if (gyro.dataReady()) {
                    double[] w = gyro.gyro();
                    long now = System.nanoTime();
                    yaw += (w[2] - offZ) * (now - last) * 1e-9;
                    last = now;
                    if (Math.sqrt(w[0] * w[0] + w[1] * w[1] + w[2] * w[2]) > 3.0) {
                        System.out.println("SHAKE");
                    }
                    if (now >= nextPrint) {
                        System.out.printf("yaw = %.3f rad%n", yaw);
                        nextPrint += 1_000_000_000L;
                    }
                }
            }

            // --- Rate-threshold events ---
            // Trigger at 100 dps on all axes with a 5-sample debounce and report the events
            // through pollInterrupt for 5 s.
            gyro.setRateThreshold(100.0, "xyz", 5, true, false);       // Set rate threshold, (thresholdDps, axes, count, latch, clearOnBelow) → void
            gyro.enableInterrupt(FXAS21002CFull.SOURCE_RATE_THRESHOLD, 1); // Enable interrupt source, (source, pin 1/2) → void
            long until = System.nanoTime() + 5_000_000_000L;
            while (System.nanoTime() < until) {
                if ((gyro.pollInterrupt() & FXAS21002CFull.SOURCE_RATE_THRESHOLD) != 0) { // Read interrupt sources, () → int
                    System.out.printf("rate threshold event: RT_SRC=0x%02X%n", gyro.readRateThreshold()); // Read RT_SRC (clears latch), () → int
                }
                Thread.sleep(50);
            }
            gyro.disableInterrupt(FXAS21002CFull.SOURCE_RATE_THRESHOLD); // Disable interrupt source, (source) → void

            // --- Temperature and self-test ---
            // The temperature sensor is 1 degC/LSB; the self-test needs a stationary device.
            System.out.println("temperature: " + gyro.temperature() + " degC"); // Read temperature, () → int °C
            int[] st = gyro.selfTest();                                // Run self-test, () → [dx, dy, dz] count deltas
            System.out.printf("self-test deltas: x=%d y=%d z=%d%n", st[0], st[1], st[2]);

            // --- Drain the FIFO in circular mode ---
            // Let the FIFO fill for 100 ms, then read everything it holds.
            gyro.setFifo(FXAS21002CFull.FIFO_CIRCULAR, 0);             // Configure FIFO, (mode, watermark 0-32) → void
            Thread.sleep(100);
            System.out.println("FIFO holds " + gyro.fifoCount() + " samples"); // Read FIFO sample count, () → int
            System.out.println("drained " + gyro.readFifo().size() + " samples"); // Drain the FIFO, () → List<[x, y, z]> rad/s
            gyro.setFifo(FXAS21002CFull.FIFO_OFF, 0);
        }
    }
}
