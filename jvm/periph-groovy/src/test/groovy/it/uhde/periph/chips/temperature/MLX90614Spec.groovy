package it.uhde.periph.chips.temperature

import it.uhde.periph.connection.MockConnection
import it.uhde.periph.connection.OutputPin
import spock.lang.Specification

class MLX90614Spec extends Specification {

    /** MLX90614 model: RAM/EEPROM words, flags and a PEC on every transfer. */
    static class SMBusMock extends MockConnection {
        final int sa
        final Map<Integer, Integer> ram = [(0x04): 0x0010, (0x05): 0x8020, (0x06): 0x3AD2, (0x07): 0x3AD2, (0x08): 0x3B00]
        final Map<Integer, Integer> eeprom = [(0x00): 0x9993, (0x01): 0x62E3, (0x04): 0xFFFF, (0x05): 0x9FB4, (0x0E): 0xBE5A,
                                              (0x1C): 0x1111, (0x1D): 0x2222, (0x1E): 0x3333, (0x1F): 0x4444]
        final List<byte[]> log = []
        final List<List<Integer>> eeWrites = []
        boolean corrupt, stuck

        SMBusMock(int sa = 0x5A) { this.sa = sa }

        int word(int cmd) {
            if (cmd == 0xF0) return 0x0010
            if (cmd < 0x20) return ram.getOrDefault(cmd, 0)
            return eeprom.getOrDefault(cmd - 0x20, 0)
        }

        @Override
        void write(byte[] data) throws IOException {
            log.add(data.clone())
            int cmd = data[0] & 0xFF
            if (data.length == 4 && cmd >= 0x20 && cmd < 0x40 && !stuck) {
                int lsb = data[1] & 0xFF, msb = data[2] & 0xFF
                if ((data[3] & 0xFF) != MLX90614Minimal.crc8(sa << 1, cmd, lsb, msb)) throw new IOException('bad PEC')
                eeprom[cmd - 0x20] = lsb | (msb << 8)
                eeWrites.add([cmd - 0x20, lsb | (msb << 8)])
            }
        }

        @Override
        byte[] writeRead(byte[] data, int n) throws IOException {
            log.add(data.clone())
            int cmd = data[0] & 0xFF
            int w = word(cmd)
            int pec = MLX90614Minimal.crc8(sa << 1, cmd, (sa << 1) | 1, w & 0xFF, w >> 8)
            if (corrupt) pec ^= 1
            return Arrays.copyOf([(byte) w, (byte) (w >> 8), (byte) pec] as byte[], n)
        }

        byte[] last() { log[-1] }
    }

    static class RecordingPin implements OutputPin {
        final List<Boolean> levels = []
        @Override void set(boolean high) { levels.add(high) }
        @Override void close() {}
    }

    def setup() {
        MLX90614Full.eepromWaitMs = 0
        MLX90614Full.wakeLowMs = 0
        MLX90614Full.wakeValidMs = 0
    }

    def "PEC matches the datasheet examples"() {
        expect:
        MLX90614Minimal.crc8(0xB4, 0x07, 0xB5, 0xD2, 0x3A) == 0x30
        MLX90614Minimal.crc8(0xB4, 0x22, 0x07, 0xC8) == 0x48
        MLX90614Minimal.crc8(0xB4, 0xFF) == 0xE8
    }

    def "construction makes no bus access"() {
        given:
        def m = new SMBusMock()

        when:
        new MLX90614Minimal(m)
        new MLX90614Full(m)

        then:
        m.log.isEmpty()
    }

    def "object word #word decodes to #celsius °C"() {
        given:
        def m = new SMBusMock()
        m.ram[0x07] = word

        expect:
        Math.abs(new MLX90614Minimal(m).readObjectTemperature() - celsius) < 0.005
        m.last() == [0x07] as byte[]

        where:
        word   | celsius
        0x3AD2 | 0x3AD2 * 0.02 - 273.15
        0x27AD | -70.01
        0x7FFF | 382.19
    }

    def "error flag and PEC mismatch throw"() {
        given:
        def m = new SMBusMock()
        def s = new MLX90614Minimal(m)

        when:
        m.ram[0x07] = 0x8000
        s.readObjectTemperature()

        then:
        thrown(IOException)

        when:
        m.ram[0x07] = 0x3AD2
        m.corrupt = true
        s.readObjectTemperature()

        then:
        thrown(IOException)
    }

    def "PEC uses the configured slave address"() {
        given:
        def other = new SMBusMock(0x5B)

        when:
        new MLX90614Minimal(other, 0x5B).readObjectTemperature()

        then:
        noExceptionThrown()

        when:
        new MLX90614Minimal(other).readObjectTemperature()

        then:
        thrown(IOException)
    }

    def "full reads"() {
        given:
        def m = new SMBusMock()
        def s = new MLX90614Full(m)

        expect:
        Math.abs(s.readAmbientTemperature() - (0x3AD2 * 0.02 - 273.15)) < 1e-9
        s.readRawIr(1) == 16
        s.readRawIr(2) == -32
        s.readRam(0x06) == 0x3AD2
        s.readEeprom(0x05) == 0x9FB4
        m.last() == [0x25] as byte[]
        s.readFlags() == 0x0010
        s.readId() == 0x4444333322221111L
        s.getAddress() == 0x5A
    }

    def "object 2 needs a dual-zone part"() {
        given:
        def m = new SMBusMock()
        def s = new MLX90614Full(m)

        when:
        s.readObject2Temperature()

        then:
        thrown(IOException)

        when:
        m.eeprom[0x05] = 0x9FB4 | 0x40

        then:
        Math.abs(s.readObject2Temperature() - (0x3B00 * 0.02 - 273.15)) < 1e-9
    }

    def "argument checks: #label"() {
        given:
        def s = new MLX90614Full(new SMBusMock())

        when:
        call(s)

        then:
        thrown(IllegalArgumentException)

        where:
        label            | call
        'raw IR channel' | { MLX90614Full d -> d.readRawIr(0) }
        'RAM address'    | { MLX90614Full d -> d.readRam(0x20) }
        'emissivity low' | { MLX90614Full d -> d.setEmissivity(0.05) }
        'emissivity high'| { MLX90614Full d -> d.setEmissivity(1.01) }
        'FIR length'     | { MLX90614Full d -> d.setFilters(64, 0) }
        'IIR code'       | { MLX90614Full d -> d.setFilters(128, 8) }
        'gain code'      | { MLX90614Full d -> d.setGain(8) }
        'address high'   | { MLX90614Full d -> d.setAddress(0x80) }
        'address zero'   | { MLX90614Full d -> d.setAddress(0) }
        'range order'    | { MLX90614Full d -> d.setRange(50.0, 0.0) }
    }

    def "EEPROM cell 0x#cell is protected"() {
        when:
        new MLX90614Full(new SMBusMock()).writeEeprom(cell, 0)

        then:
        thrown(IllegalArgumentException)

        where:
        cell << [0x0F, 0x19, 0x1C, 0x1D, 0x1E, 0x1F, 0x20]
    }

    def "EEPROM write erases, writes and verifies"() {
        given:
        def m = new SMBusMock()

        when:
        new MLX90614Full(m).writeEeprom(0x02, 0xC807)

        then:
        m.eeWrites == [[2, 0], [2, 0xC807]]
        m.log.any { Arrays.equals(it, [0x22, 0x07, 0xC8, 0x48] as byte[]) }

        when:
        def stuck = new SMBusMock()
        stuck.stuck = true
        new MLX90614Full(stuck).writeEeprom(0x02, 1)

        then:
        thrown(IOException)
    }

    def "settings change only their bits"() {
        given:
        def m = new SMBusMock()
        def s = new MLX90614Full(m)
        int filtered = (0x9FB4 & ~0x0707) | 0x0401

        when:
        s.setEmissivity(0.95)

        then:
        m.eeprom[0x04] == 62258
        s.getEmissivity() == 62258 / 65535.0d

        when:
        s.setFilters(128, 1)

        then:
        m.eeprom[0x05] == filtered

        when:
        s.setGain(3)

        then:
        m.eeprom[0x05] == ((filtered & ~0x3800) | (3 << 11))
        s.getConfig() == m.eeprom[0x05]

        when:
        s.setAddress(0x5B)

        then:
        m.eeprom[0x0E] == 0xBE5B

        when:
        s.setRange(0.0, 50.0)
        double[] r = s.getRange()

        then:
        m.eeprom[0x01] == 27315
        m.eeprom[0x00] == 32315
        Math.abs(r[0]) < 1e-9
        Math.abs(r[1] - 50.0) < 1e-9
    }

    def "sleep frame and wake pulse"() {
        given:
        def m = new SMBusMock()
        def pin = new RecordingPin()
        def s = new MLX90614Full(m, 0x5A, pin)

        when:
        s.sleep()

        then:
        m.last() == [0xFF, 0xE8] as byte[]

        when:
        s.wake()

        then:
        pin.levels == [false, true]

        when:
        new MLX90614Full(m).wake()

        then:
        thrown(IOException)
    }
}
