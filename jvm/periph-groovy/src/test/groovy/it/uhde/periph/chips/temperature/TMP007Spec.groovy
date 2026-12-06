package it.uhde.periph.chips.temperature

import it.uhde.periph.connection.MockConnection
import spock.lang.Specification

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

class TMP007Spec extends Specification {

    /** Pointer-addressed 16-bit register file: each pointer owns its bytes (the shared mock overlaps byte slots). */
    static class PointerMock extends MockConnection {
        final Map<Integer, byte[]> regs = new ConcurrentHashMap<>()
        final List<byte[]> log = new CopyOnWriteArrayList<>()

        PointerMock() {
            set(0x1F, 0x0078); set(0x02, 0x1140); set(0x04, 0x4000); set(0x05, 0x0000)
        }

        void set(int reg, int w) { regs.put(reg, [(byte) (w >> 8), (byte) w] as byte[]) }

        int word(int reg) {
            byte[] b = regs.get(reg)
            b == null ? 0 : (((b[0] & 0xFF) << 8) | (b[1] & 0xFF))
        }

        @Override
        void write(byte[] data) throws IOException {
            log.add(data.clone())
            if (data.length == 3) set(data[0] & 0xFF, ((data[1] & 0xFF) << 8) | (data[2] & 0xFF))
        }

        @Override
        byte[] writeRead(byte[] data, int n) throws IOException {
            log.add(data.clone())
            int w = word(data[0] & 0xFF)
            return Arrays.copyOf([(byte) (w >> 8), (byte) w] as byte[], n)
        }
    }

    def "Construction reads the device ID only"() {
        given:
        def m = new PointerMock()

        when:
        new TMP007Minimal(m)

        then:
        m.log.size() == 1
        m.log[0] == [0x1F] as byte[]
    }

    def "A wrong device ID fails"() {
        given:
        def m = new PointerMock()
        m.set(0x1F, 0)

        when:
        new TMP007Minimal(m)

        then:
        thrown(IOException)
    }

    def "Temperature decoding"() {
        given:
        def m = new PointerMock()
        def s = new TMP007Minimal(m)

        expect:
        m.set(0x03, word)
        s.objectTemperature() == expected

        where:
        word   | expected
        0x0C80 | 25.0d
        0x3200 | 100.0d
        0xE000 | -64.0d
        0xFFFC | -0.03125d
    }

    def "Die temperature and nDV"() {
        given:
        def m = new PointerMock()
        def s = new TMP007Minimal(m)
        m.set(0x01, 0x0C80)

        expect:
        s.dieTemperature() == 25.0d

        when:
        m.set(0x03, 0x3201)
        s.objectTemperature()

        then:
        thrown(IllegalStateException)
    }

    def "CONFIG read-modify-write"() {
        given:
        def m = new PointerMock()
        def s = new TMP007Full(m)

        when:
        s.setConversionRate(3)

        then:
        m.word(0x02) == (0x1140 | (3 << 9))
        s.conversionTime() == 2.01d

        when:
        s.setConversionRate(8)

        then:
        thrown(IllegalArgumentException)

        when:
        s.setTransientCorrection(false)
        s.setAlertMode(true)
        s.powerDown()

        then:
        (m.word(0x02) & 0x0040) == 0
        (m.word(0x02) & 0x0020) == 0x0020
        (m.word(0x02) & 0x1000) == 0

        when:
        s.powerUp()
        m.log.clear()
        s.reset()

        then:
        (m.word(0x02) & 0x1000) == 0 // RST write replaced CONFIG
        m.log[0] == [0x02, 0x80, 0x00] as byte[]
        m.log.last() == [0x1F] as byte[]
    }

    def "Raw counts, voltage and status"() {
        given:
        def m = new PointerMock()
        def s = new TMP007Full(m)
        m.set(0x03, 0x3200); m.set(0x01, 0x1900); m.set(0x00, 0x0100)

        expect:
        s.objectTemperatureRaw() == 0x0C80
        s.dieTemperatureRaw() == 0x0640
        Math.abs(s.sensorVoltage() - 256 * 156.25e-9d) < 1e-15
        s.dataValid()
        s.dataReady()
        s.deviceId() == 0x0078

        when:
        m.set(0x00, 0xFF00)
        m.set(0x03, 0x3201)
        m.set(0x04, 0xE200)

        then:
        Math.abs(s.sensorVoltage() + 256 * 156.25e-9d) < 1e-15
        !s.dataValid()
        s.readStatus() == 0xE200
    }

    def "Limits"() {
        given:
        def m = new PointerMock()
        def s = new TMP007Full(m)

        when:
        s.setObjectLimits(20.0d, 40.0d)
        s.setDieLimits(-10.0d, 85.5d)

        then:
        m.word(0x07) == (40 << 6)
        m.word(0x06) == (80 << 6)
        m.word(0x09) == ((-20 & 0x3FF) << 6)
        m.word(0x08) == (171 << 6)
        s.getObjectLimits() == [20.0d, 40.0d] as double[]
        s.getDieLimits() == [-10.0d, 85.5d] as double[]

        when:
        s.setObjectLimits(-300.0d, 300.0d)

        then:
        s.getObjectLimits() == [-256.0d, 255.5d] as double[]

        when:
        s.setObjectLimits(0.24d, 0.26d)

        then:
        s.getObjectLimits() == [0.0d, 0.5d] as double[]
    }

    def "Coefficients"() {
        given:
        def m = new PointerMock()
        def s = new TMP007Full(m)
        m.set(0x0A, 0x260E); m.set(0x0C, 0xFF9B); m.set(0x10, 0xFFF0)

        when:
        def co = s.getCoefficients()

        then:
        co.size() == 9
        Math.abs(co.get("S0") - 0x260E * 4.5475e-18d) < 1e-24
        Math.abs(co.get("A2") + 101 * 5.96e-08d) < 1e-15
        Math.abs(co.get("C2") + 4.768e-02d) < 1e-12

        when:
        s.setCoefficients([A1: 0.001d, C2: -0.0477d] as Map<String, Double>)

        then:
        m.word(0x0B) == (int) Math.round(0.001d / 3.815e-06d)
        m.word(0x10) == ((-1 & 0xFFF) << 4)

        when:
        s.setCoefficients([X1: 1.0d] as Map<String, Double>)

        then:
        thrown(IllegalArgumentException)
    }

    def "Interrupt mask handling"() {
        given:
        def m = new PointerMock()
        def s = new TMP007Full(m)

        when:
        s.enableInterrupt(TMP007Full.SOURCE_OBJECT_HIGH)

        then:
        m.word(0x05) == 0xA000

        when:
        s.enableInterrupt(TMP007Full.SOURCE_OBJECT_LOW | TMP007Full.SOURCE_DATA_INVALID)

        then:
        m.word(0x05) == 0xB200

        when:
        s.disableInterrupt(TMP007Full.SOURCE_OBJECT_HIGH)

        then:
        m.word(0x05) == 0x9200

        when:
        s.enableInterrupt(bad)

        then:
        thrown(IllegalArgumentException)

        where:
        bad << [0, 0x0001, 0x8000]
    }
}
