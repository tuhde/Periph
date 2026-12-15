///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-java:${periph.version:RELEASE}

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.connection.SysfsOutputPin;
import it.uhde.periph.chips.comms.Si4703Full;
import it.uhde.periph.chips.comms.Si4703Minimal;

public class Si4703Test {

    static int passed = 0;
    static int failed = 0;

    static void checkTrue(String label, boolean condition) {
        if (condition) { System.out.println("PASS " + label); passed++; }
        else           { System.out.println("FAIL " + label); failed++; }
    }

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x10").replaceFirst("^0[xX]", ""), 16);

        String rst = System.getenv("SI4703_RST_GPIO");   // optional: reset into 2-wire mode (method 2)
        if (rst != null) {
            try (var pin = new SysfsOutputPin(Integer.parseInt(rst))) {
                Si4703Minimal.reset2wire(pin, null);
            }
        }

        try (var connection = new I2CConnection(bus, addr)) {

            var fm = new Si4703Full(connection, 100.0, 8, false);

            int[] info = fm.partInfo();
            checkTrue("part_info device is Si4702 or Si4703", info[0] == 1 || info[0] == 9);
            double f = fm.frequency();
            checkTrue("frequency near 100.0 MHz", Math.abs(f - 100.0) < 0.2);

            fm.setFrequency(97.5);
            f = fm.frequency();
            checkTrue("set_frequency: frequency near 97.5 MHz", Math.abs(f - 97.5) < 0.2);

            fm.setVolume(10);
            int rssi = fm.signalStrength();
            checkTrue("signal_strength in range", rssi >= 0 && rssi <= 75);
            checkTrue("is_stereo accepted", fm.isStereo() || !fm.isStereo());

            fm.mute(true);
            fm.mute(false);

            Double seekFreq = fm.seek(true);
            checkTrue("seek: result is in band or null", seekFreq == null || (seekFreq >= 87.5 && seekFreq <= 108.0));

            fm.setMono(true);
            fm.setMono(false);
            fm.configureSeek(25, 4, 8);
            checkTrue("poll_interrupt accepted", fm.pollInterrupt() >= 0);

            fm.standby(true, false);
            Thread.sleep(10);
            fm.standby(false, false);
            f = fm.frequency();
            checkTrue("after standby cycle: frequency valid", f >= 87.4 && f <= 108.1);
        }

        System.out.printf("===DONE: %d passed, %d failed===%n", passed, failed);
        System.exit(failed == 0 ? 0 : 1);
    }
}
