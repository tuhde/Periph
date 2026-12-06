package it.uhde.periph.chips.gyroscope

import it.uhde.periph.connection.MockConnection
import spock.lang.Specification

import java.util.concurrent.CopyOnWriteArrayList
import java.util.function.IntConsumer

class FXAS21002CSpec extends Specification {

    static final double K = Math.PI / 180.0d

    private static MockConnection mock() {
        def c = new MockConnection()
        c.setRegister(0x0C, 0xD7)
        c
    }

    private static int reg(MockConnection c, int r) {
        c.registers().get(r)
    }

    /** Data bytes of every single-byte write to r, in order. */
    private static List<Integer> writesTo(MockConnection c, int r) {
        c.writes().findAll { it.length == 2 && (it[0] & 0xFF) == r }.collect { it[1] & 0xFF }
    }

    def "minimal init and gyro"() {
        given:
        def c = mock()
        def gyro = new FXAS21002CMinimal(c)

        expect:
        reg(c, 0x0D) == 0x03
        reg(c, 0x13) == 0x0E
        writesTo(c, 0x13).first() == 0x0C
        writesTo(c, 0x13).last() == 0x0E

        when: "X=256, Y=0, Z=-256 big-endian"
        c.setRegister(0x01, 0x01, 0x00, 0x00, 0x00, 0xFF, 0x00)
        def xyz = gyro.gyro()
        double exp = 256 * 7.8125e-3d * K

        then:
        Math.abs(xyz[0] - exp) < 1e-9
        xyz[1] == 0.0d
        Math.abs(xyz[2] + exp) < 1e-9
    }

    def "rejects wrong WHO_AM_I"() {
        given:
        def c = new MockConnection()
        c.setRegister(0x0C, 0xD4)

        when:
        new FXAS21002CMinimal(c)

        then:
        thrown(IOException)
    }

    def "configure and conversions"() {
        given:
        def c = mock()
        def gyro = new FXAS21002CFull(c)
        c.writes().clear()

        when:
        gyro.configure(200.0d, 500, 1, true)

        then:
        reg(c, 0x0D) == 0x42
        (reg(c, 0x15) & 0x01) == 1
        reg(c, 0x13) == (0x0A | 0x02)
        (writesTo(c, 0x13).first() & 0x03) == 0
        (writesTo(c, 0x13).last() & 0x03) == 0x02

        when:
        c.setRegister(0x01, 0x00, 0x64, 0, 0, 0, 0)

        then:
        gyro.gyroRaw() == [100, 0, 0] as int[]
        Math.abs(gyro.gyroDps()[0] - 100 * 31.25e-3d) < 1e-9

        when:
        gyro.configure(100.5d, 250, 0, false)

        then:
        thrown(IllegalArgumentException)

        when:
        gyro.configure(100.0d, 300, 0, false)

        then:
        thrown(IllegalArgumentException)

        when:
        gyro.configure(100.0d, 250, 3, false)

        then:
        thrown(IllegalArgumentException)
    }

    def "modes, status and reset"() {
        given:
        def c = mock()
        def gyro = new FXAS21002CFull(c)

        when:
        gyro.setMode(FXAS21002CFull.MODE_STANDBY)

        then:
        (reg(c, 0x13) & 0x03) == 0

        when:
        gyro.setMode(FXAS21002CFull.MODE_READY)

        then:
        (reg(c, 0x13) & 0x03) == 1

        when:
        gyro.setMode(FXAS21002CFull.MODE_ACTIVE)

        then:
        (reg(c, 0x13) & 0x03) == 2

        when:
        gyro.setMode('sleep')

        then:
        thrown(IllegalArgumentException)

        when:
        c.setRegister(0x12, 0xE2)
        c.setRegister(0x07, 0x08)

        then:
        gyro.temperature() == -30
        gyro.dataReady()
        gyro.readStatus() == 0x08
        gyro.whoAmI() == 0xD7

        when:
        c.setRegister(0x07, 0x07)

        then:
        !gyro.dataReady()

        when:
        c.writes().clear()
        c.failNextWrites(1, 0)
        gyro.reset()

        then:
        writesTo(c, 0x13).first() == 0x40
        reg(c, 0x13) == 0x0C
        reg(c, 0x0D) == 0x03
    }

    def "filters and FIFO"() {
        given:
        def c = mock()
        def gyro = new FXAS21002CFull(c)

        when:
        gyro.setHighPass(true, 2)

        then:
        (reg(c, 0x0D) & 0x1C) == 0x14
        (reg(c, 0x0D) & 0x03) == 0x03

        when:
        gyro.setHighPass(false, 0)

        then:
        (reg(c, 0x0D) & 0x1C) == 0

        when:
        gyro.setHighPass(true, 4)

        then:
        thrown(IllegalArgumentException)

        when:
        gyro.setFifo(FXAS21002CFull.FIFO_CIRCULAR, 10)

        then:
        reg(c, 0x09) == 0x4A

        when:
        gyro.setFifo(FXAS21002CFull.FIFO_STOP, 32)

        then:
        reg(c, 0x09) == 0xA0

        when:
        gyro.setFifo(FXAS21002CFull.FIFO_OFF, 0)

        then:
        reg(c, 0x09) == 0x00

        when:
        gyro.setFifo('bogus', 0)

        then:
        thrown(IllegalArgumentException)

        when:
        c.setRegister(0x08, 0xC3)

        then:
        gyro.fifoCount() == 3

        when:
        c.setRegister(0x08, 0x02)
        c.setRegister(0x01, 0x00, 0x10, 0x00, 0x20, 0x00, 0x30)
        def samples = gyro.readFifo()

        then:
        samples.size() == 2
        Math.abs(samples[0][2] - 0x30 * 7.8125e-3d * K) < 1e-9

        when:
        gyro.setWrapToOne(true)

        then:
        (reg(c, 0x15) & 0x08) == 0x08

        when:
        gyro.setWrapToOne(false)

        then:
        (reg(c, 0x15) & 0x08) == 0
    }

    def "rate threshold"() {
        given:
        def c = mock()
        def gyro = new FXAS21002CFull(c)

        when: "one THS step = 2.0 dps at ±250 dps, so 100 dps gives THS 49"
        gyro.setRateThreshold(100.0d, 'xz', 5, true, true)

        then:
        reg(c, 0x0E) == (0x08 | 0x05)
        reg(c, 0x10) == (0x80 | 49)
        reg(c, 0x11) == 5

        when:
        gyro.setRateThreshold(100000.0d, 'xyz', 1, false, false)

        then:
        reg(c, 0x10) == 127

        when:
        gyro.setRateThreshold(1.0d, 'q', 1, false, false)

        then:
        thrown(IllegalArgumentException)

        when:
        c.setRegister(0x0F, 0x6A)

        then:
        gyro.readRateThreshold() == 0x6A
    }

    def "interrupts"() {
        given:
        def c = mock()
        def gyro = new FXAS21002CFull(c)

        when:
        gyro.setInterruptPin(true, true)
        gyro.enableInterrupt(FXAS21002CFull.SOURCE_DATA_READY, 1)
        gyro.enableInterrupt(FXAS21002CFull.SOURCE_RATE_THRESHOLD, 2)
        gyro.enableInterrupt(FXAS21002CFull.SOURCE_FIFO, 1)

        then:
        reg(c, 0x14) == (0xC0 | 0x10 | 0x0C | 0x03)

        when:
        gyro.disableInterrupt(FXAS21002CFull.SOURCE_DATA_READY)

        then:
        (reg(c, 0x14) & 0x04) == 0
        (reg(c, 0x14) & 0x03) == 0x03

        when:
        gyro.enableInterrupt(FXAS21002CFull.SOURCE_FIFO, 3)

        then:
        thrown(IllegalArgumentException)

        when:
        gyro.enableInterrupt(0x03, 1)

        then:
        thrown(IllegalArgumentException)

        when:
        c.setRegister(0x0B, 0x0F)

        then:
        gyro.pollInterrupt() == 0x07
    }

    def "onInterrupt polling dispatches the status"() {
        given:
        def c = mock()
        def gyro = new FXAS21002CFull(c)
        def seen = new CopyOnWriteArrayList<Integer>()

        when:
        gyro.onInterrupt({ int s -> seen.add(s) } as IntConsumer)
        c.setRegister(0x0B, 0x01)
        Thread.sleep(80)
        gyro.offInterrupt()

        then:
        seen.contains(0x01)

        when:
        gyro.onInterrupt({ int s -> } as IntConsumer, 3)

        then:
        thrown(IllegalArgumentException)
    }

    def "self test"() {
        given:
        def c = mock()
        def gyro = new FXAS21002CFull(c)
        c.setRegister(0x01, 0x00, 0x10, 0x00, 0x20, 0x00, 0x30)

        expect:
        gyro.selfTest().length == 3
        reg(c, 0x13) == 0x0E
        reg(c, 0x0D) == 0x03
        writesTo(c, 0x13).any { (it & 0x20) != 0 }
    }
}
