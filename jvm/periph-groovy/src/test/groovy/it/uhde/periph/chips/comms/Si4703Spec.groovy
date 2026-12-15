package it.uhde.periph.chips.comms

import it.uhde.periph.connection.Connection
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.OutputPin
import spock.lang.Specification

class Si4703Spec extends Specification {

    /** Simulated Si4702/03: no register pointer, writes start at 0x02, reads at 0x0A. */
    static class Sim implements Connection {
        int[] r = new int[16]
        List<byte[]> writes = []
        int seekTarget = 0x0A0

        Sim(int dev, int deviceId) {
            r[0] = deviceId
            r[1] = dev << 6
            r[7] = 0x0100
        }

        void write(byte[] data) {
            writes.add((byte[]) data.clone())
            for (int i = 0; i < data.length.intdiv(2); i++) {
                int idx = 2 + i
                int old = r[idx]
                r[idx] = ((data[2 * i] & 0xFF) << 8) | (data[2 * i + 1] & 0xFF)
                if (idx == 3) {
                    if ((r[3] & 0x8000) != 0 && (old & 0x8000) == 0) {
                        r[11] = r[3] & 0x3FF
                        r[10] |= 0x4000
                    } else if ((r[3] & 0x8000) == 0) {
                        r[10] &= ~0x4000
                    }
                }
                if (idx == 2) {
                    if ((r[2] & 0x0100) != 0 && (old & 0x0100) == 0) {
                        r[11] = seekTarget & 0x3FF
                        r[10] |= 0x4000
                        if (seekTarget == 0xFFFF) r[10] |= 0x2000
                    } else if ((r[2] & 0x0100) == 0) {
                        r[10] &= ~(0x4000 | 0x2000)
                    }
                }
            }
        }

        byte[] read(int n) {
            byte[] out = new byte[n]
            int idx = 0x0A
            for (int i = 0; i < n.intdiv(2); i++) {
                out[2 * i] = (byte) (r[idx] >> 8)
                out[2 * i + 1] = (byte) r[idx]
                idx = (idx + 1) & 0x0F
            }
            return out
        }

        byte[] writeRead(byte[] data, int n) { new byte[n] }
        void enable() { }
        void disable() { }
        boolean isEnabled() { true }
        InputPin intPin() { null }
        OutputPin enPin() { null }
        void close() { }
    }

    private static Si4703Full chip(Sim sim) { new Si4703Full(sim, 100.0d, 8, false) }

    def "init sequence"() {
        given:
        def sim = new Sim(9, 0x1242)
        def fm = chip(sim)

        expect:
        (sim.r[2] & 0x4001) == 0x4001
        (sim.r[2] & 0x0400) != 0
        (sim.r[4] & 0x0800) != 0
        sim.r[5] == ((0x19 << 8) | 0x10 | 8)
        sim.r[6] == 0x48
        (sim.r[3] & 0x3FF) == 125
        sim.r[7] == 0x0100
        sim.writes.every { it.length <= 10 }
        fm.partInfo() == [9, 0, 0] as int[]
        fm.hasRds()
    }

    def "not found and Si4702"() {
        when:
        new Si4703Minimal(new Sim(9, 0x1234))
        then:
        thrown(IOException)

        when:
        def fm = chip(new Sim(1, 0x1242))
        then:
        !fm.hasRds()

        when:
        fm.enableRds(true)
        then:
        thrown(UnsupportedOperationException)
    }

    def "crystal start-up writes TEST1 first"() {
        given:
        def sim = new Sim(9, 0x1242)
        def fm = new Si4703Full(sim, 100.0d, 8, true)

        expect:
        sim.r[7] == 0x8100
        sim.writes[0].length == 12

        when:
        fm.setGpio(3, Si4703Minimal.GPIO_LOW)
        then:
        thrown(IllegalArgumentException)
    }

    def "tune, volume, mute and seek"() {
        given:
        def sim = new Sim(9, 0x1242)
        def fm = chip(sim)

        when:
        fm.setFrequency(97.5d)
        then:
        (sim.r[3] & 0x3FF) == 100
        Math.abs(fm.frequency() - 97.5d) < 0.001d

        when:
        fm.setFrequency(80.0d)
        then:
        thrown(IllegalArgumentException)

        when:
        fm.setVolume(15)
        then:
        (sim.r[5] & 0xF) == 15

        when:
        fm.setVolume(16)
        then:
        thrown(IllegalArgumentException)

        when:
        fm.mute(true)
        then:
        (sim.r[2] & 0x4000) == 0

        when:
        fm.mute(false)
        def f = fm.seek(true)
        then:
        (sim.r[2] & 0x4000) != 0
        f != null
        Math.abs(f - 103.5d) < 0.001d
        (sim.r[2] & 0x0100) == 0
        (sim.r[2] & 0x0200) != 0

        when:
        sim.seekTarget = 0xFFFF
        then:
        fm.seek(false) == null
        (sim.r[2] & 0x0200) == 0
    }

    def "configuration"() {
        given:
        def sim = new Sim(9, 0x1242)
        def fm = chip(sim)

        when:
        fm.configure(Si4703Minimal.BAND_JAPAN, Si4703Minimal.SPACE_50K, 75, true)
        then:
        ((sim.r[5] >> 6) & 3) == 2
        ((sim.r[5] >> 4) & 3) == 2
        (sim.r[4] & 0x0800) == 0
        (sim.r[2] & 0x0400) == 0
        Math.abs(fm.frequency() - 90.0d) < 0.001d

        when:
        fm.configure(3, 0, 50, false)
        then:
        thrown(IllegalArgumentException)

        when:
        fm.configureSeek(30, 5, 10)
        fm.setMono(true)
        fm.setSoftmute(false, 2, 3)
        fm.setExtendedVolumeRange(true)
        fm.setStereoBlend(2)
        fm.setAgc(false)
        fm.setGpio(1, Si4703Minimal.GPIO_HIGH)
        fm.setGpio(2, Si4703Minimal.GPIO_FUNCTION)
        fm.setGpio(3, Si4703Minimal.GPIO_LOW)
        then:
        (sim.r[5] >> 8) == 30
        (sim.r[6] & 0xFF) == 0x5A
        (sim.r[2] & 0x2000) != 0
        (sim.r[2] & 0x8000) != 0
        (sim.r[6] >> 12) == 0xB
        (sim.r[6] & 0x0100) != 0
        ((sim.r[4] >> 6) & 3) == 2
        (sim.r[4] & 0x0400) != 0
        (sim.r[4] & 0x3F) == 0x27
    }

    def "status and RDS"() {
        given:
        def sim = new Sim(9, 0x1242)
        def fm = chip(sim)

        when:
        sim.r[10] = 0x1000 | 0x0100 | 50
        then:
        fm.signalStrength() == 50
        fm.isStereo()
        !fm.isStation()

        when:
        sim.r[10] = 0x0100 | 50
        then:
        fm.isStation()

        when:
        sim.r[10] = 0x0100 | 10
        then:
        !fm.isStation()

        when:
        fm.enableRds(true)
        sim.r[10] = 0x8000 | 0x0800
        sim.r[12] = 0x1111; sim.r[13] = 0x2222; sim.r[14] = 0x3333; sim.r[15] = 0x4444
        sim.r[11] = 0
        then:
        (sim.r[4] & 0x1000) != 0
        (sim.r[2] & 0x0800) != 0
        fm.rdsReady()
        fm.rdsSynchronized()
        fm.readRdsGroup() == [0x1111, 0x2222, 0x3333, 0x4444] as int[]

        when:
        sim.r[11] = 3 << 14
        then:
        fm.readRdsGroup() == null

        when:
        sim.r[11] = 1 << 14
        then:
        fm.readRdsGroup(1) != null
        fm.readRdsGroup(0) == null
    }

    def "standby and interrupt"() {
        given:
        def sim = new Sim(9, 0x1242)
        def fm = chip(sim)
        fm.mute(true)
        fm.enableRds(true)

        when:
        fm.standby(true, true)
        then:
        (sim.r[4] & 0x1000) == 0
        (sim.r[7] & 0x4000) != 0

        when:
        fm.setFrequency(100.0d)
        then:
        thrown(IllegalStateException)

        when:
        sim.r[2] = 0
        fm.standby(false, false)
        then:
        (sim.r[7] & 0x4000) == 0
        (sim.r[2] & 0x4001) == 0x0001
        (sim.r[4] & 0x1000) != 0
        (sim.r[3] & 0x3FF) == 125

        when:
        fm.enableInterrupt(Si4703Minimal.SOURCE_SEEK_TUNE_COMPLETE | Si4703Minimal.SOURCE_RDS_READY)
        then:
        (sim.r[4] & 0xC000) == 0xC000
        ((sim.r[4] >> 2) & 3) == 1

        when:
        fm.disableInterrupt(Si4703Minimal.SOURCE_RDS_READY)
        then:
        ((sim.r[4] >> 2) & 3) == 1

        when:
        fm.disableInterrupt(Si4703Minimal.SOURCE_SEEK_TUNE_COMPLETE)
        sim.r[10] = 0xC000
        then:
        ((sim.r[4] >> 2) & 3) == 0
        fm.pollInterrupt() == 3
    }

    def "reset2wire sequence"() {
        given:
        List<String> log = []
        def pin = { String name ->
            new OutputPin() {
                void set(boolean high) { log.add(name + (high ? 'H' : 'L')) }
                void close() { }
            }
        }

        when:
        Si4703Minimal.reset2wire(pin('rst'), pin('sdio'))
        then:
        log == ['sdioL', 'rstL', 'rstH']

        when:
        log.clear()
        Si4703Minimal.reset2wire(pin('rst'), null)
        then:
        log == ['rstL', 'rstH']
    }
}
