///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.comms.TEA5767Full;

public class TEA5767Test {

    static int passed = 0;
    static int failed = 0;

    static void checkTrue(String label, boolean condition) {
        if (condition) { System.out.println("PASS " + label); passed++; }
        else           { System.out.println("FAIL " + label); failed++; }
    }

    static boolean near(double a, double b) {
        return Math.abs(a - b) < 0.06;
    }

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x60").replaceFirst("^0[xX]", ""), 16);

        try (var connection = new I2CConnection(bus, addr)) {
            var fm = new TEA5767Full(connection, 100.0);

            checkTrue("is_ready after init", fm.isReady());
            checkTrue("frequency near 100.0 MHz", near(fm.frequency(), 100.0));

            fm.setFrequency(97.5);
            checkTrue("set_frequency: frequency near 97.5 MHz", near(fm.frequency(), 97.5));
            boolean rejected = false;
            try { fm.setFrequency(120.0); } catch (IllegalArgumentException e) { rejected = true; }
            checkTrue("set_frequency rejects 120 MHz", rejected);

            var s = fm.readStatus();
            checkTrue("signal_level in range", s.signalLevel() >= 0 && s.signalLevel() <= 15);
            checkTrue("if_counter in range", s.ifCounter() >= 0 && s.ifCounter() <= 127);

            fm.mute(true);
            fm.mute(false);
            checkTrue("mute/unmute keeps frequency", near(fm.frequency(), 97.5));

            Double found = fm.seek(true);
            checkTrue("seek: frequency matches chip", found == null || near(fm.frequency(), found));

            fm.configure(TEA5767Full.BAND_US_EUROPE, TEA5767Full.CLOCK_32K, false,
                    TEA5767Full.DE_EMPHASIS_50US, TEA5767Full.SSL_MID);
            fm.setFrequency(100.0);
            checkTrue("low-side injection: frequency near 100.0 MHz", near(fm.frequency(), 100.0));
            fm.configure(TEA5767Full.BAND_US_EUROPE, TEA5767Full.CLOCK_32K, true,
                    TEA5767Full.DE_EMPHASIS_50US, TEA5767Full.SSL_MID);

            fm.standby(true);
            Thread.sleep(10);
            fm.standby(false);
            checkTrue("after standby cycle: is_ready", fm.isReady());
        }

        System.out.printf("===DONE: %d passed, %d failed===%n", passed, failed);
        System.exit(failed == 0 ? 0 : 1);
    }
}
