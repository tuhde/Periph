///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-java:1.6.1

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.temperature.Mlx90640Full;
import it.uhde.periph.chips.temperature.Mlx90640Minimal;

// Hardware test: no EEPROM write (the I²C address change is only checked for its guard).
public class Mlx90640Test {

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

    static boolean plausible(double[] v) {
        for (double t : v) if (!Double.isNaN(t) && (t < -40 || t > 300)) return false;
        return true;
    }

    static int valid(double[] v) {
        int n = 0;
        for (double t : v) if (!Double.isNaN(t)) n++;
        return n;
    }

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x33").replaceFirst("^0[xX]", ""), 16);

        try (var connection = new I2CConnection(bus, addr, null, null, 2)) {
            var minimal = new Mlx90640Minimal(connection);
            minimal.init();
            double[] frame = minimal.readFrame();
            checkTrue("frame", frame.length == 768 && plausible(frame) && valid(frame) >= 760);
            double amb = minimal.readAmbient();
            checkTrue("ambient", amb > -40 && amb < 85);

            var full = new Mlx90640Full(connection);
            full.init();
            int control = full.readRegister(0x800D);
            checkTrue("control_chess", (control & 0x1000) != 0);
            var a = full.readSubpage();
            var b = full.readSubpage();
            checkTrue("subpages_alternate", a.subpage != b.subpage);
            int n = valid(a.values);
            checkTrue("subpage_half_valid", n >= 380 && n <= 384);
            double px = full.readPixel(12, 16);
            checkTrue("read_pixel", px > -40 && px < 300);
            checkTrue("read_pixel_range", threw(IllegalArgumentException.class, () -> full.readPixel(0, 32)));
            int[] raw = full.readRaw();
            checkTrue("read_raw", raw.length == 832 && raw[778] != 0);

            full.clearDataReady();
            checkTrue("data_ready_cleared", !full.dataReady());
            Thread.sleep(1200);
            checkTrue("data_ready_set", full.dataReady());

            full.setRefreshRate(4);
            checkTrue("refresh_rate", full.getRefreshRate() == 4);
            checkTrue("refresh_rate_invalid", threw(IllegalArgumentException.class, () -> full.setRefreshRate(3)));
            full.setResolution(19);
            checkTrue("resolution", full.getResolution() == 19);
            checkTrue("frame_19bit", plausible(full.readFrame()));
            full.setResolution(18);
            full.setSubpageMode(Mlx90640Full.SubpageMode.SUBPAGE1);
            checkTrue("subpage_mode_reg", (full.readRegister(0x800D) & 0x0079) == 0x0019);
            full.clearDataReady();
            Thread.sleep(600);
            checkTrue("subpage_repeat", full.readSubpage().subpage == 1 && full.readSubpage().subpage == 1);
            full.setSubpageMode(Mlx90640Full.SubpageMode.ALTERNATE);
            full.setChessMode(false);
            checkTrue("interleaved", (full.readRegister(0x800D) & 0x1000) == 0);
            full.setChessMode(true);

            full.setEmissivity(0.95);
            checkTrue("emissivity_get", full.getEmissivity() == 0.95);
            checkTrue("emissivity_range", threw(IllegalArgumentException.class, () -> full.setEmissivity(0.0)));
            full.setEmissivity(1.0);
            full.setReflectedTemperature(20.0);
            checkTrue("reflected_frame", plausible(full.readFrame()));
            full.setReflectedTemperature(null);

            checkTrue("bad_pixels_few", full.badPixels().size() <= 8);
            full.correctBadPixels(true);
            checkTrue("corrected_frame_valid", valid(full.readFrame()) == 768);
            full.correctBadPixels(false);

            checkTrue("i2c_address_guard", threw(IllegalStateException.class, () -> full.setI2cAddress(0x34, false)));
            checkTrue("write_register_eeprom", threw(IllegalArgumentException.class, () -> full.writeRegister(0x240C, 0x1901)));
            full.writeRegister(0x800D, control);
            checkTrue("write_register", full.readRegister(0x800D) == control);
        }
        System.out.printf("===DONE: %d passed, %d failed===%n", passed, failed);
        System.exit(failed == 0 ? 0 : 1);
    }
}
