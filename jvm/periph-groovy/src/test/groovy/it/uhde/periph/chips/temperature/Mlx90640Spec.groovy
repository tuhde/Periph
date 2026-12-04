package it.uhde.periph.chips.temperature

import it.uhde.periph.connection.MockConnection
import spock.lang.Specification

/**
 * The EEPROM holds the calibration words of datasheet Table 12 and every pixel word of pixel
 * (12, 16); the RAM holds the input data of Table 11. The datasheet prints To = 80.36 °C for pixel
 * (12, 16), but that number uses pix_OS_CP_SP1 = 21.63, an arithmetic slip (its formula gives
 * 25.78); with the pixel's own subpage-0 compensation pixel the same steps give 80.153 °C.
 */
class Mlx90640Spec extends Specification {

    static final List<Integer> CAL = [0x4210, 0xFFBB, 0x0202, 0xF202, 0xF2F2, 0xE2E2, 0xD1E1, 0xB1D1,
            0xF10F, 0xF00F, 0xE0EF, 0xE0EF, 0xE1E1, 0xF3F2, 0xF404, 0xE504,
            0x79A6, 0x2F44, 0xFFDD, 0x2210, 0x3333, 0x2233, 0xEF01, 0x9ACC,
            0xEEDC, 0x10FF, 0x2221, 0x3333, 0x2333, 0x0112, 0xEEFF, 0xBBDD,
            0x18EF, 0x2FF1, 0x5952, 0x9D68, 0x5454, 0x0994, 0x6956, 0x5354,
            0x2363, 0xE446, 0xFBB5, 0x044B, 0xF020, 0x9797, 0x9797, 0x2889]
    static final int PIXEL_WORD = 0x08A0, FAILED = 5, OUTLIER = 100, EXAMPLE = 11 * 32 + 15
    static final double EXAMPLE_TO = 80.153d

    /** MLX90640 model: clearing new_data makes the other subpage available. */
    static class WordMock extends MockConnection {
        Map<Integer, Integer> words = [:]
        List<List<Integer>> writes = []
        boolean autoNewData = true
        int maxRead

        WordMock() {
            setAddressWidth(2)
            CAL.eachWithIndex { v, i -> words[0x2410 + i] = v }
            for (int p = 0; p < 768; p++) { words[0x2440 + p] = PIXEL_WORD; words[0x0400 + p] = 609 }
            words[0x2440 + FAILED] = 0
            words[0x2440 + OUTLIER] = PIXEL_WORD | 1
            [0x240C: 0x1901, 0x240F: 0xBE33, 0x800D: 0x1901, 0x8000: 0x0008, 0x0700: 0x4BF2, 0x0708: 0xFFCA,
             0x070A: 0x1881, 0x0720: 0x06AF, 0x0728: 0xFFC8, 0x072A: 0xCCC5].each { k, v -> words[k] = v }
        }

        int w(int a) { words.getOrDefault(a, 0) }

        int[] ram() {
            int[] r = new int[832]
            for (int i = 0; i < 832; i++) r[i] = (short) w(0x0400 + i)
            r
        }

        @Override
        void write(byte[] d) throws IOException {
            if (d.length != 4) return
            int reg = ((d[0] & 0xFF) << 8) | (d[1] & 0xFF)
            int v = ((d[2] & 0xFF) << 8) | (d[3] & 0xFF)
            writes << [reg, v]
            if (reg == 0x8000) {
                int old = w(0x8000)
                if ((v & 8) == 0 && (old & 8) != 0) words[0x8000] = ((old ^ 1) & 7) | (autoNewData ? 8 : 0)
                return
            }
            words[reg] = v
        }

        @Override
        byte[] writeRead(byte[] d, int n) {
            maxRead = Math.max(maxRead, n)
            int reg = ((d[0] & 0xFF) << 8) | (d[1] & 0xFF)
            byte[] out = new byte[n]
            for (int i = 0; i < n.intdiv(2); i++) {
                int v = w(reg + i)
                out[2 * i] = (byte) (v >> 8)
                out[2 * i + 1] = (byte) v
            }
            out
        }
    }

    static Mlx90640Full full(WordMock c) {
        Mlx90640Full f = new Mlx90640Full(c) { @Override protected void delayMs(long ms) {} }
        f.init()
        f
    }

    static int valid(double[] v) {
        int n = 0
        for (double t : v) if (!Double.isNaN(t)) n++
        n
    }

    def "calibration and the datasheet worked example"() {
        given:
        def c = new WordMock()
        def m = new Mlx90640Minimal(c) { @Override protected void delayMs(long ms) {} }

        expect:
        c.maxRead == 0

        when:
        m.init()
        double[] vt = m.vddTa(c.ram(), 0x1901)
        double[] pp = m.pixelParams(EXAMPLE)

        then:
        c.maxRead <= 64 && c.writes.isEmpty()
        Math.abs(vt[0] - 3.3186237d) < 1e-6d
        Math.abs(vt[1] - 39.184d) < 1e-3d
        m.kVdd == -3168d && m.vdd25 == -13056d && m.ktPtat == 42.25d && m.vPtat25 == 12273d && m.alphaPtat == 9d
        pp[0] == -75d && Math.abs(pp[1] - 1.26223312690854e-07d) < 1e-15d && pp[2] == 0.005126953125d && pp[3] == 0.5d
        m.gainEe == 6383d && m.tgc == 1d && m.ksTa == -0.001953125d && m.resEe == 2
        m.ct as List == [-40d, 0d, 160d, 320d]
        Math.abs(m.ksTo[1] - -0.00080108642578125d) < 1e-12d
        m.offsetCp as List == [-75d, -77d]
        Math.abs(m.alphaCp[0] - 4.07453626394272e-09d) < 1e-18d
        Math.abs(m.alphaCp[1] - 3.85171006200835e-09d) < 1e-18d
        m.ktaCp == 0.00457763671875d && m.kvCp == 0.5d
        m.ilChess as List == [1.25d, 3d, 0.125d]
        m.calChess

        when:
        double[] frame = m.readFrame()

        then:
        frame.length == 768
        Math.abs(frame[EXAMPLE] - EXAMPLE_TO) < 0.01d
        Double.isNaN(frame[FAILED])
        valid(frame) == 767
        c.writes.count { it[0] == 0x8000 && (it[1] & 8) == 0 } == 2
        c.maxRead <= 64
        Math.abs(m.readAmbient() - 39.184d) < 1e-3d

        when:
        c.autoNewData = false
        c.words[0x8000] = 0
        m.readFrame()

        then:
        thrown(Mlx90640Minimal.Mlx90640Exception)
    }

    def "subpages, single pixel, raw RAM and new_data"() {
        given:
        def c = new WordMock()
        def f = full(c)

        when:
        def s0 = f.readSubpage()
        def s1 = f.readSubpage()

        then:
        s0.subpage == 0 && Double.isNaN(s0.values[EXAMPLE - 1]) && Math.abs(s0.values[EXAMPLE] - EXAMPLE_TO) < 0.01d
        s1.subpage == 1 && !Double.isNaN(s1.values[EXAMPLE - 1]) && Double.isNaN(s1.values[EXAMPLE])
        Math.abs(f.readPixel(11, 15) - EXAMPLE_TO) < 0.01d

        when:
        f.readPixel(24, 0)

        then:
        thrown(IllegalArgumentException)

        when:
        int[] raw = f.readRaw()
        c.words[0x8000] = 0x0009
        boolean ready = f.dataReady()
        f.clearDataReady()
        def cleared = c.writes.last()
        c.words[0x8000] = 0

        then:
        raw.length == 832 && raw[810] == -13115 && raw[367] == 609
        ready
        cleared == [0x8000, 0x0001]
        !f.dataReady()
    }

    def "control register 1 and step mode"() {
        given:
        def c = new WordMock()
        def f = full(c)

        when:
        f.setRefreshRate(4)

        then:
        c.w(0x800D) == 0x1981 && f.getRefreshRate() == 4d

        when:
        f.setRefreshRate(3)

        then:
        thrown(IllegalArgumentException)

        when:
        f.setRefreshRate(2)
        f.setResolution(16)

        then:
        c.w(0x800D) == 0x1101 && f.getResolution() == 16
        Math.abs(f.vddTa(c.ram(), 0x1101)[0] - ((4d * -13115 + 13056) / -3168 + 3.3d)) < 1e-9d

        when:
        f.setResolution(20)

        then:
        thrown(IllegalArgumentException)

        when:
        f.setResolution(18)
        f.setChessMode(false)
        int chessOff = c.w(0x800D)
        f.setChessMode(true)
        f.setSubpageMode(Mlx90640Full.SubpageMode.SUBPAGE1)
        int sp1 = c.w(0x800D)
        f.setSubpageMode(Mlx90640Full.SubpageMode.SUBPAGE0)
        int sp0 = c.w(0x800D)
        f.setSubpageMode(Mlx90640Full.SubpageMode.ALTERNATE)
        int alt = c.w(0x800D)
        c.words[0x8000] = 0
        f.stepMeasurement()

        then:
        chessOff == 0x0901 && sp1 == 0x1919 && sp0 == 0x1909 && alt == 0x1901
        c.writes.last() == [0x8000, 0x0020]
    }

    def "emissivity, reflected temperature and bad pixels"() {
        given:
        def c = new WordMock()
        def f = full(c)

        when:
        f.setEmissivity(0.05d)

        then:
        thrown(IllegalArgumentException)

        when:
        f.setEmissivity(1.1d)

        then:
        thrown(IllegalArgumentException)

        when:
        f.setEmissivity(0.95d)
        c.words[0x8000] = 0x0008
        double lowEps = f.readSubpage().values[EXAMPLE]
        f.setEmissivity(0.9d)
        f.setReflectedTemperature(60d)
        c.words[0x8000] = 0x0008
        double hot = f.readSubpage().values[EXAMPLE]
        f.setReflectedTemperature(null)
        c.words[0x8000] = 0x0008
        double auto = f.readSubpage().values[EXAMPLE]
        f.setEmissivity(1.0d)

        then:
        lowEps > EXAMPLE_TO + 0.5d
        hot < auto
        f.getEmissivity() == 1.0d

        when:
        c.words[0x8000] = 0x0008
        double[] plain = f.readFrame()
        f.correctBadPixels(true)
        c.words[0x8000] = 0x0008
        double[] fixed = f.readFrame()

        then:
        f.badPixels() == [FAILED, OUTLIER]
        Math.abs(fixed[FAILED] - (plain[FAILED - 1] + plain[FAILED + 1] + plain[FAILED + 32]) / 3) < 1e-9d
        !Double.isNaN(plain[OUTLIER])
        Math.abs(fixed[OUTLIER] - (plain[OUTLIER - 32] + plain[OUTLIER + 32] + plain[OUTLIER - 1] + plain[OUTLIER + 1]) / 4) < 1e-9d
    }

    def "I2C address and raw registers"() {
        given:
        def c = new WordMock()
        def f = full(c)

        when:
        f.setI2cAddress(0x34, false)

        then:
        thrown(IllegalStateException)

        when:
        f.setI2cAddress(0x80, true)

        then:
        thrown(IllegalArgumentException)

        when:
        c.writes.clear()
        f.setI2cAddress(0x34, true)
        int control = f.readRegister(0x800D)
        f.writeRegister(0x800D, 0x1981)

        then:
        c.writes[0..1] == [[0x240F, 0x0000], [0x240F, 0xBE34]]
        control == 0x1901
        c.w(0x800D) == 0x1981

        when:
        f.writeRegister(0x2410, 0)

        then:
        thrown(IllegalArgumentException)

        when:
        f.writeRegister(0x800D, 0x10000)

        then:
        thrown(IllegalArgumentException)
    }
}
