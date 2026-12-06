package it.uhde.periph.chips.memory

import it.uhde.periph.connection.MockConnection
import spock.lang.Specification

class Eeram47xxxSpec extends Specification {

    private static MockConnection mock(int width) {
        def c = new MockConnection()
        c.setAddressWidth(width)
        c
    }

    def "SRAM access"() {
        given:
        def sram = mock(2)
        def ctrl = mock(1)
        def ram = new Eeram47xxxFull(sram, 512, ctrl)

        expect:
        sram.writes().isEmpty() && ctrl.writes().isEmpty()
        ram.size() == 512
        new Eeram47xxxFull(sram, 2048, ctrl).size() == 2048

        when:
        new Eeram47xxxMinimal(sram, 100)

        then:
        thrown(IllegalArgumentException)

        when:
        sram.setRegister(0x01FF, 0x42)

        then:
        ram.readByte(0x01FF) == 0x42
        sram.writes().last() == [0x01, 0xFF] as byte[]

        when:
        ram.writeByte(0x0010, 0x99)

        then:
        sram.registers().get(0x0010) == 0x99
        sram.writes().last() == [0x00, 0x10, 0x99] as byte[]

        when:
        ram.readByte(512)

        then:
        thrown(IllegalArgumentException)

        when: "70 bytes at maxChunk=30 -> 30 + 30 + 10"
        byte[] data = (0..<70).collect { (byte) it } as byte[]
        sram.writes().clear()
        ram.write(0x0100, data)

        then:
        ram.maxChunk == 30
        sram.writes().size() == 3
        sram.writes()[0].length == 32
        sram.writes()[2].length == 12
        sram.writes()[1][1] == 30

        when:
        sram.writes().clear()
        def back = ram.read(0x0100, 70)

        then:
        back == data
        sram.writes().size() == 3

        when:
        ram.fill(0x0000, 65, 0xAB)

        then:
        (0..<65).every { sram.registers().get(it) == 0xAB }
        sram.registers().get(65) == null

        when:
        ram.write(0x01FF, [1, 2] as byte[])

        then:
        thrown(IllegalArgumentException)

        when:
        ram.read(0x01F0, 0x20)

        then:
        thrown(IllegalArgumentException)
    }

    def "STATUS register"() {
        given:
        def ctrl = mock(1)
        def ram = new Eeram47xxxFull(mock(2), 512, ctrl)
        ctrl.setRegister(0x00, 0x80 | (5 << 2) | 0x02 | 0x01)

        expect:
        ram.readStatus() == 0x97
        ram.arrayModified()
        ram.autoStoreEnabled()
        ram.event()
        ram.blockProtect() == 5

        when:
        ctrl.setRegister(0x00, 0x00)
        ram.setAutoStore(true)

        then:
        ctrl.writes().last() == [0x00, 0x02] as byte[]

        when:
        ram.setBlockProtect(3)

        then:
        ctrl.writes().last() == [0x00, 0x02 | (3 << 2)] as byte[]

        when:
        ram.setAutoStore(false)

        then:
        ctrl.writes().last() == [0x00, 3 << 2] as byte[]

        when:
        ctrl.setRegister(0x00, 0x80 | (3 << 2) | 0x02 | 0x01)
        ram.clearEvent()

        then:
        ctrl.writes().last() == [0x00, (3 << 2) | 0x02] as byte[]

        when:
        ram.setBlockProtect(8)

        then:
        thrown(IllegalArgumentException)
    }

    def "Store and Recall"() {
        given:
        def ctrl = mock(1)
        def ram = new Eeram47xxxFull(mock(2), 2048, ctrl)

        when:
        ram.store()

        then:
        ctrl.writes().size() == 1
        ctrl.writes().last() == [0x55, 0x33] as byte[]

        when:
        ram.recall()

        then:
        ctrl.writes().last() == [0x55, 0xDD] as byte[]
    }

    def "minimal class"() {
        given:
        def ram = new Eeram47xxxMinimal(mock(2))

        when:
        ram.writeByte(0x0005, 0x77)

        then:
        ram.readByte(0x0005) == 0x77
    }
}
