package it.uhde.periph.chips.comms

import it.uhde.periph.connection.MockConnection
import spock.lang.Specification

class TEA5767Spec extends Specification {

    // Bit constants mirrored from TEA5767Minimal (protected there, re-declared
    // here to build expected values).
    private static final int MUTE = 0x80, SM = 0x40
    private static final int SUD = 0x80, MS = 0x08, MR = 0x04, ML = 0x02
    private static final int STBY = 0x40, BL = 0x20, SMUTE = 0x08, HCC = 0x04, SNC = 0x02
    private static final int PLLREF = 0x80, DTC = 0x40
    private static final int RF = 0x80, BLF = 0x40, STEREO = 0x80

    // Datasheet example: 100 MHz, high side, 32.768 kHz -> N = 12234 = 0x2FCA.
    private static final List<Integer> INIT = [0x2F, 0xCA, 0x50, 0x1E, 0x00]
    private static final List<Integer> INIT_UP = [0x2F, 0xCA, SUD | 0x50, 0x1E, 0x00]

    private static byte[] b(List<Integer> v) {
        byte[] out = new byte[v.size()]
        v.eachWithIndex { int x, int i -> out[i] = (byte) x }
        out
    }

    private static byte[] status(int pll, boolean rf = true, boolean blf = false, boolean stereo = false,
                                 int ifCount = 0x37, int level = 0) {
        b([(rf ? RF : 0) | (blf ? BLF : 0) | ((pll >> 8) & 0x3F), pll & 0xFF,
           (stereo ? STEREO : 0) | ifCount, level << 4, 0])
    }

    private static byte[] withPll(List<Integer> w, int pll) {
        def o = new ArrayList<Integer>(w)
        o[0] = (o[0] & 0xC0) | (pll >> 8)
        o[1] = pll & 0xFF
        b(o)
    }

    private static List make() {
        def conn = new MockConnection()
        conn.queueRead(status(0x2FCA))
        [conn, new TEA5767Full(conn)]
    }

    private static byte[] last(MockConnection conn) {
        conn.writes()[conn.writes().size() - 1]
    }

    def "PLL conversion matches the datasheet formula"() {
        expect:
        TEA5767Minimal.freqToPll(f, high, clock) == n
        Math.abs(TEA5767Minimal.pllToFreq(n, high, clock) - f) < 1e-9

        where:
        f     | high  | clock                    || n
        100.0 | true  | TEA5767Minimal.CLOCK_32K || 12234
        87.5  | true  | TEA5767Minimal.CLOCK_32K || 10709
        100.1 | true  | TEA5767Minimal.CLOCK_32K || 12247
        100.0 | true  | TEA5767Minimal.CLOCK_13M || 8018
        100.0 | false | TEA5767Minimal.CLOCK_32K || 12180
    }

    def "init writes the defaults"() {
        when:
        def (MockConnection conn, TEA5767Full fm) = make()
        conn.queueRead(status(0x2FCA))

        then:
        conn.writes().size() == 1
        conn.writes()[0] == b(INIT)
        fm.frequency() == 100.0d
    }

    def "init rejects an out-of-range frequency"() {
        when:
        new TEA5767Minimal(new MockConnection(), 75.0d)

        then:
        thrown(IllegalArgumentException)
    }

    def "setFrequency tunes"() {
        given:
        def (MockConnection conn, TEA5767Full fm) = make()
        conn.queueRead(status(10709))

        when:
        fm.setFrequency(87.5d)

        then:
        last(conn) == withPll(INIT, 10709)
    }

    def "setFrequency rejects out-of-range values"() {
        given:
        def (MockConnection conn, TEA5767Full fm) = make()
        int n = conn.writes().size()

        when:
        fm.setFrequency(110.0d)

        then:
        thrown(IllegalArgumentException)
        conn.writes().size() == n
    }

    def "mute sets and clears MUTE"() {
        given:
        def (MockConnection conn, TEA5767Full fm) = make()

        when:
        fm.mute(true)

        then:
        last(conn) == b([0x2F | MUTE, 0xCA, 0x50, 0x1E, 0x00])

        when:
        fm.mute(false)

        then:
        last(conn) == b(INIT)
    }

    def "seek up finds a station and clears SM"() {
        given:
        def (MockConnection conn, TEA5767Full fm) = make()
        conn.queueRead(status(12369))
        conn.queueRead(status(12369))
        int start = 12247 // 100.1 MHz

        when:
        Double found = fm.seek(true)

        then:
        conn.writes()[1] == b([SM | MUTE | (start >> 8), start & 0xFF, SUD | 0x50, 0x1E, 0x00])
        conn.writes()[2] == withPll(INIT_UP, 12369)
        Math.abs(found - 101.1d) < 1e-9
    }

    def "seek down starts one step below"() {
        given:
        def (MockConnection conn, TEA5767Full fm) = make()
        conn.queueRead(status(12369))
        conn.queueRead(status(12369))
        int start = 12222 // 99.9 MHz

        when:
        fm.seek(false)

        then:
        conn.writes()[1] == b([SM | MUTE | (start >> 8), start & 0xFF, 0x50, 0x1E, 0x00])
    }

    def "seek at the band limit returns null and re-tunes"() {
        given:
        def (MockConnection conn, TEA5767Full fm) = make()
        conn.queueRead(status(13211, true, true))
        conn.queueRead(status(0x2FCA))

        expect:
        fm.seek(true) == null
        last(conn) == b(INIT_UP)
    }

    def "seek keeps the caller's mute state"() {
        given:
        def (MockConnection conn, TEA5767Full fm) = make()
        fm.mute(true)
        conn.queueRead(status(12369))
        conn.queueRead(status(12369))

        when:
        fm.seek(true)

        then:
        (last(conn)[0] & MUTE) != 0
    }

    def "configure 13 MHz clock"() {
        given:
        def (MockConnection conn, TEA5767Full fm) = make()
        conn.queueRead(status(8018))

        when:
        fm.configure(TEA5767Full.BAND_US_EUROPE, TEA5767Full.CLOCK_13M, true,
                TEA5767Full.DE_EMPHASIS_50US, TEA5767Full.SSL_MID)
        conn.queueRead(status(8018))

        then:
        last(conn) == b([8018 >> 8, 8018 & 0xFF, 0x50, 0x0E, 0x00])
        fm.frequency() == 100.0d
    }

    def "configure 6.5 MHz clock sets PLLREF"() {
        given:
        def (MockConnection conn, TEA5767Full fm) = make()
        conn.queueRead(status(8018))

        when:
        fm.configure(TEA5767Full.BAND_US_EUROPE, TEA5767Full.CLOCK_6M5, true,
                TEA5767Full.DE_EMPHASIS_50US, TEA5767Full.SSL_MID)

        then:
        last(conn) == b([8018 >> 8, 8018 & 0xFF, 0x50, 0x0E, PLLREF])
    }

    def "configure low side, Japan, 75 us, SSL high"() {
        given:
        def (MockConnection conn, TEA5767Full fm) = make()
        conn.queueRead(status(12180))

        when:
        fm.configure(TEA5767Full.BAND_JAPAN, TEA5767Full.CLOCK_32K, false,
                TEA5767Full.DE_EMPHASIS_75US, TEA5767Full.SSL_HIGH)
        conn.queueRead(status(12180))

        then:
        last(conn) == b([12180 >> 8, 12180 & 0xFF, 0x60, 0x1E | BL, DTC])
        fm.frequency() == 100.0d
    }

    def "configure rejects an invalid stop level"() {
        given:
        def (MockConnection conn, TEA5767Full fm) = make()

        when:
        fm.configure(0, 0, true, 0, 0)

        then:
        thrown(IllegalArgumentException)
    }

    def "audio setters"() {
        given:
        def (MockConnection conn, TEA5767Full fm) = make()

        when:
        fm.setMono(true)
        then:
        last(conn) == b([0x2F, 0xCA, 0x50 | MS, 0x1E, 0x00])

        when:
        fm.setChannelMute(true, false)
        then:
        last(conn) == b([0x2F, 0xCA, 0x50 | MS | ML, 0x1E, 0x00])

        when:
        fm.setChannelMute(false, true)
        then:
        last(conn) == b([0x2F, 0xCA, 0x50 | MS | MR, 0x1E, 0x00])

        when:
        fm.setSoftMute(false)
        then:
        last(conn) == b([0x2F, 0xCA, 0x50 | MS | MR, 0x1E & ~SMUTE, 0x00])

        when:
        fm.setHighCutControl(false)
        then:
        last(conn) == b([0x2F, 0xCA, 0x50 | MS | MR, 0x1E & ~SMUTE & ~HCC, 0x00])

        when:
        fm.setStereoNoiseCancel(false)
        then:
        last(conn) == b([0x2F, 0xCA, 0x50 | MS | MR, 0x1E & ~SMUTE & ~HCC & ~SNC, 0x00])
    }

    def "ports and search indicator"() {
        given:
        def (MockConnection conn, TEA5767Full fm) = make()

        when:
        fm.setPort(1, true)
        then:
        last(conn) == b([0x2F, 0xCA, 0x51, 0x1E, 0x00])

        when:
        fm.setPort(2, true)
        then:
        last(conn) == b([0x2F, 0xCA, 0x51, 0x9E, 0x00])

        when:
        fm.setSearchIndicator(true)
        then:
        last(conn) == b([0x2F, 0xCA, 0x51, 0x9F, 0x00])

        when:
        fm.setPort(3, true)
        then:
        thrown(IllegalArgumentException)
    }

    def "standby cycle"() {
        given:
        def (MockConnection conn, TEA5767Full fm) = make()

        when:
        fm.standby(true)
        then:
        last(conn) == b([0x2F, 0xCA, 0x50, 0x1E | STBY, 0x00])

        when:
        conn.queueRead(status(0x2FCA))
        fm.standby(false)
        then:
        last(conn) == b(INIT)
    }

    def "status accessors"() {
        given:
        def (MockConnection conn, TEA5767Full fm) = make()
        conn.queueRead(status(0x2FCA, false))
        conn.queueRead(status(0x2FCA, true, true))
        conn.queueRead(status(0x2FCA, true, false, true))
        conn.queueRead(status(0x2FCA, true, false, false, 0x37, 11))
        conn.queueRead(status(0x2FCA, true, false, false, 0x36))
        conn.queueRead(status(12369, true, false, true, 0x38, 9))

        expect:
        !fm.isReady()
        fm.bandLimitReached()
        fm.isStereo()
        fm.signalLevel() == 11
        fm.ifCounter() == 0x36

        when:
        def s = fm.readStatus()

        then:
        Math.abs(s.frequencyMhz - 101.1d) < 1e-9
        s.ready
        !s.bandLimit
        s.stereo
        s.signalLevel == 9
        s.ifCounter == 0x38
    }
}
