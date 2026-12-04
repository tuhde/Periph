package it.uhde.periph.chips.temperature

import it.uhde.periph.connection.MockConnection
import spock.lang.Specification

class Mlx90632Spec extends Specification {

    /** MLX90632 model: 16-bit words at 16-bit addresses, status/control side effects, EEPROM unlock. */
    static class WordMock extends MockConnection {
        Map<Integer, Integer> words = [:]
        List<List<Integer>> eeWrites = []
        boolean unlocked, violation, autoNewData = true
        int resets, socCount

        WordMock() {
            setAddressWidth(2)
            [[0x240C, 0x00587F5B], [0x240E, 0x04A10289], [0x2410, -432392], [0x2412, 0x1E0F], [0x2424, 4859535],
             [0x2426, 5686508], [0x2428, 53855361], [0x242A, 42874149], [0x242C, -14556410]].each { s32(it[0], it[1]) }
            [0x242E: 9728, 0x242F: 10752, 0x2481: 16384, 0x2482: 0, 0x2405: 0x1111, 0x2406: 0x2222, 0x2407: 0x3333,
             0x2409: 0x0105, 0x24E1: 0x820D, 0x24E2: 0x821D, 0x3001: 0x0006, 0x3FFF: 0].each { k, v -> words[k] = v }
        }

        void s32(int a, int v) { words[a] = v & 0xFFFF; words[a + 1] = (v >>> 16) & 0xFFFF }
        int w(int a) { words.getOrDefault(a, 0) }
        void setRam(int n, int... vals) { vals.eachWithIndex { v, i -> words[0x4000 + n - 1 + i] = v & 0xFFFF } }
        void setStatus(int pos) { words[0x3FFF] = (w(0x3FFF) & ~0x7C) | 1 | (pos << 2) }

        @Override
        void write(byte[] d) throws IOException {
            if (d.length != 4) return
            int reg = ((d[0] & 0xFF) << 8) | (d[1] & 0xFF)
            int v = ((d[2] & 0xFF) << 8) | (d[3] & 0xFF)
            if (reg == 0x3005) {
                if (v == 0x0006) { resets++; words[0x3001] = 0x0006; words[0x3FFF] = w(0x3FFF) & ~0x0100 }
                else if (v == 0x554C) unlocked = true
                return
            }
            if (reg >= 0x2400 && reg <= 0x24FF) {
                if (!unlocked || (w(0x3001) & 6) != 0) violation = true
                unlocked = false
                eeWrites << [reg, v]
            } else if (reg == 0x3001 && (v & 0x0008) != 0) {
                socCount++
                v &= ~0x0008
                if (autoNewData) words[0x3FFF] = w(0x3FFF) | 1
            }
            words[reg] = v
        }

        @Override
        byte[] writeRead(byte[] d, int n) {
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

    static class FastFull extends Mlx90632Full {
        FastFull(MockConnection c) { super(c) }
        @Override protected void delayMs(long ms) {}
    }

    static class FastMinimal extends Mlx90632Minimal {
        FastMinimal(MockConnection c) { super(c) }
        @Override protected void delayMs(long ms) {}
    }

    static final int RAM6 = 19874, RAM9 = 23030
    static final double FA = 53855361 / Math.pow(2, 46)

    static double pre(double num, double amb, double ref, double k) { ((num / 12) / (ref + k * amb / 12)) * 524288 }
    static double amb() { pre(RAM6, RAM6, RAM9, 9.5d) }
    static double taExp() {
        double d = amb() - 0x00587F5B / 256.0d
        0x1E0F / 256.0d + d / (0x04A10289 / 1048576.0d) + (-432392 / Math.pow(2, 44)) * d * d
    }
    static double rawS(double to, double eps, double fa) {
        double taDut = (amb() - 5686508 / 256.0d) / (4859535 / 65536.0d) + 25
        double alpha = eps * fa * (1 + (-14556410 / Math.pow(2, 36)) * (to - 25) + (42874149 / Math.pow(2, 36)) * (taDut - 25))
        double sto = alpha * (Math.pow(to + 273.15d, 4) - Math.pow(taDut + 273.15d, 4))
        sto / 524288 * 12 * (RAM9 + 10.5d * RAM6 / 12)
    }

    def "worked example: AMB pre-calculation and ambient conversion"() {
        expect:
        Math.abs(pre(22500, 22500, 23000, 9.5d) - 24086.738d) < 0.001

        when:
        WordMock c = new WordMock()
        c.s32(0x240C, 0); c.s32(0x240E, 1 << 20); c.s32(0x2410, 0); c.s32(0x2412, 0)
        c.setRam(4, 0, 0, 22500, 0, 0, 23000)
        FastMinimal m = new FastMinimal(c)
        m.init()
        c.setStatus(1)

        then:
        Math.abs(m.read()[1] - 24086.738d) < 0.001
    }

    def "minimal: init, read at both positions and timeouts"() {
        given:
        WordMock c = new WordMock()
        c.words[0x3FFF] = 1
        FastMinimal m = new FastMinimal(c)

        when:
        m.init()

        then:
        (c.w(0x3FFF) & 0x0100) != 0
        (c.w(0x3FFF) & 1) == 0
        m.gb == 9.5d
        m.ka == 10.5d

        when:
        int s1 = (int) rawS(36.6d, 1, FA)
        int s2 = (int) rawS(60, 1, FA)
        c.setRam(4, s1, s1 + 1, RAM6, s2, s2 + 1, RAM9)
        c.setStatus(1)
        double[] r = m.read()

        then:
        Math.abs(r[0] - 36.6d) < 0.02
        Math.abs(r[1] - taExp()) < 1e-9
        (c.w(0x3FFF) & 1) == 0

        when:
        c.setStatus(2)

        then:
        Math.abs(m.read()[0] - 60) < 0.02

        when:
        c.autoNewData = false
        m.read()

        then:
        thrown(Mlx90632Minimal.Mlx90632Exception)

        when:
        WordMock b = new WordMock()
        b.words[0x3FFF] = 0x0200
        new FastMinimal(b).init()

        then:
        thrown(Mlx90632Minimal.Mlx90632Exception)
    }

    def "full: readers, flags, emissivity and modes"() {
        given:
        WordMock c = new WordMock()
        FastFull f = new FastFull(c)
        f.init()
        int s1 = (int) rawS(36.6d, 1, FA)
        c.setRam(4, s1, s1 + 1, RAM6, s1, s1 + 1, RAM9)

        when:
        c.setStatus(1)
        double obj = f.readObject()
        c.setStatus(1)
        double amb = f.readAmbient()

        then:
        Math.abs(obj - 36.6d) < 0.02
        Math.abs(amb - taExp()) < 1e-9
        f.readRaw() as List == [s1, s1 + 1, RAM6, s1, s1 + 1, RAM9]

        when:
        c.setRam(4, -5)
        c.setStatus(2)

        then:
        f.readRaw()[0] == -5
        f.newData()
        f.cyclePosition() == 2

        when:
        f.clearNewData()

        then:
        !f.newData()

        when:
        f.setEmissivity(0.05d)

        then:
        thrown(IllegalArgumentException)

        when:
        f.setEmissivity(0.95d)
        int se = (int) rawS(36.6d, 0.95d, FA)
        c.setRam(4, se, se, RAM6, se, se, RAM9)
        c.setStatus(1)

        then:
        Math.abs(f.readObject() - 36.6d) < 0.03
        f.getEmissivity() == 0.95d

        when:
        List<Integer> bits = Mlx90632Full.Mode.values().collect { Mlx90632Full.Mode m ->
            f.setMode(m)
            c.w(0x3001) & 6
        }

        then:
        bits == [0, 2, 4, 6]
    }

    def "full: step measurement and measurement type"() {
        given:
        WordMock c = new WordMock()
        FastFull f = new FastFull(c)
        f.init()
        int s1 = (int) rawS(36.6d, 1, FA)
        c.setRam(4, s1, s1 + 1, RAM6, s1, s1 + 1, RAM9)

        when:
        f.setMode(Mlx90632Full.Mode.STEP)
        double[] r = f.measureOnce()

        then:
        c.socCount == 2
        Math.abs(r[0] - 36.6d) < 0.02
        (c.w(0x3001) & 6) == 4

        when:
        f.setMode(Mlx90632Full.Mode.CONTINUOUS)
        c.resets = 0
        f.setMeasurementType(true)
        double sx = rawS(36.6d, 1, FA / 2)
        int half = (int) (sx / 2)
        c.setRam(52, 200, 100, RAM6, 50, 150, RAM9, half, (int) sx - half - 100, 0)
        c.words[0x3FFF] = c.w(0x3FFF) | 1
        r = f.read()

        then:
        c.resets == 1
        ((c.w(0x3001) >> 4) & 0x1F) == 0x11
        (c.w(0x3001) & 6) == 6
        Math.abs(r[0] - 36.6d) < 0.02
        Math.abs(r[1] - taExp()) < 1e-9
        f.readRaw().length == 9

        when:
        f.setMeasurementType(false)

        then:
        ((c.w(0x3001) >> 4) & 0x1F) == 0
        f.readRaw().length == 6
    }

    def "full: refresh rate, IDs, reset and raw registers"() {
        given:
        WordMock c = new WordMock()
        FastFull f = new FastFull(c)
        f.init()

        expect:
        f.getRefreshRate() == 2.0d

        when:
        f.setRefreshRate(8, false)

        then:
        thrown(IllegalStateException)
        c.eeWrites.isEmpty()

        when:
        f.setRefreshRate(3, true)

        then:
        thrown(IllegalArgumentException)

        when:
        f.setRefreshRate(8, true)

        then:
        c.eeWrites == [[0x24E1, 0], [0x24E1, 0x840D], [0x24E2, 0], [0x24E2, 0x841D]]
        !c.violation
        f.getRefreshRate() == 8.0d
        (c.w(0x3001) & 6) == 6

        when:
        c.eeWrites.clear()
        f.setRefreshRate(8, true)

        then:
        c.eeWrites.isEmpty()
        f.productCode() == 0x0105
        f.chipId() as List == [0x1111, 0x2222, 0x3333]

        when:
        c.resets = 0
        c.words[0x3001] = 0x0116
        f.softReset()

        then:
        c.resets == 1
        c.w(0x3001) == 0x0006
        f.readRegister(0x2409) == 0x0105

        when:
        f.writeRegister(0x24C0, 1)

        then:
        thrown(IllegalArgumentException)

        when:
        f.writeRegister(0x25C0, 0x1234)

        then:
        c.w(0x25C0) == 0x1234
    }
}
