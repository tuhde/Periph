///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-java:${periph.version:RELEASE}

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.connection.SysfsOutputPin;
import it.uhde.periph.chips.comms.Si4703Full;
import it.uhde.periph.chips.comms.Si4703Minimal;

public class Complete {
    public static void main(String[] args) throws Exception {
        String rst = System.getenv("SI4703_RST_GPIO");                   // optional sysfs GPIO number wired to RST (method 2: GPIO1/GPIO3 strapped high)
        if (rst != null) {
            try (var pin = new SysfsOutputPin(Integer.parseInt(rst))) {
                Si4703Minimal.reset2wire(pin, null);                    // reset into 2-wire mode, (rst, sdio=null) — before the bus is opened
            }
        }
        try (var connection = new I2CConnection(1, 0x10)) {              // open I²C bus 1, device 0x10, (bus, address) → I2CConnection
            var fm = new Si4703Full(connection, 100.0, 8, false);        // construct driver, (connection, frequencyMhz=100.0, volume=8, crystalOscillator=false) → Si4703Full

            fm.setFrequency(97.5);                                       // tune, (frequencyMhz) — nearest channel; blocks until STC
            System.out.printf("%.2f MHz%n", fm.frequency());             // read tuned frequency, () → double MHz
            fm.setVolume(10);                                            // set volume, (level 0-15)
            fm.mute(false);                                              // mute/unmute, (enable)
            System.out.println(fm.seek(true));                           // seek, (up=true) → Double or null

            fm.configure(Si4703Full.BAND_US_EUROPE, Si4703Full.SPACE_100K, 50, false); // band/spacing/de-emphasis/seek wrap, (band, space, deEmphasisUs=50, seekWrap=false) — re-tunes
            fm.configureSeek(25, 4, 8);                                  // seek qualifiers, (threshold 0-127, snr 0-7, impulse 0-15)
            fm.setMono(false);                                           // force mono, (enable)
            fm.setSoftmute(true, 0, 0);                                  // soft mute, (enable, rate 0-3, attenuation 0-3)
            fm.setExtendedVolumeRange(false);                            // -30 dB volume range, (enable)
            fm.setStereoBlend(0);                                        // stereo/mono blend, (range 0-3)
            fm.setAgc(true);                                             // AGC, (enable)
            fm.setGpio(1, Si4703Full.GPIO_HIGH_Z);                       // GPIO1..3 mode, (pin, mode)

            System.out.println(fm.signalStrength() + " dBuV");           // RSSI, () → int 0-75
            System.out.println(fm.isStereo() + " " + fm.isStation());    // stereo / valid station, () → boolean
            System.out.println(java.util.Arrays.toString(fm.partInfo())); // part info, () → {device, revision, firmware}

            if (fm.hasRds()) {                                           // Si4703 only, () → boolean
                fm.enableRds(true);                                      // enable RDS, (enable)
                Thread.sleep(1000);
                System.out.println(fm.rdsSynchronized() + " " + fm.rdsReady());  // RDS synchronised / group ready, () → boolean
                System.out.println(java.util.Arrays.toString(fm.readRdsGroup())); // raw RDS blocks, (maxErrors=2) → int[4] or null
            }

            fm.enableInterrupt(Si4703Full.SOURCE_SEEK_TUNE_COMPLETE);    // GPIO2 interrupt sources, (source)
            System.out.println(fm.pollInterrupt());                      // pending sources, () → int
            fm.onInterrupt(s -> System.out.println("interrupt " + s));   // subscribe, (callback) — falling edge on intPin, else polling
            fm.offInterrupt();                                           // unsubscribe, ()
            fm.disableInterrupt(Si4703Full.SOURCE_SEEK_TUNE_COMPLETE);   // disable sources, (source)

            fm.standby(true, false);                                     // power down, (enable, audioHighImpedance=false)
            Thread.sleep(10);
            fm.standby(false, false);                                    // power up and re-tune
        }
    }
}
