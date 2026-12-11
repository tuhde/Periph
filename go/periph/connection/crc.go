package connection

// Shared CRC routines used by chip drivers and connections.

// CRC8 computes a CRC-8 over data, MSB first, no reflection, no final XOR.
// Polynomial 0x31 with init 0xFF is the Sensirion CRC (CRC8(0xBE 0xEF) =
// 0x92); init 0x00 is the Si7021 / HTU21D-F / HTU31D variant.
func CRC8(data []byte, polynomial, init byte) byte {
	crc := init
	for _, b := range data {
		crc ^= b
		for i := 0; i < 8; i++ {
			if crc&0x80 != 0 {
				crc = crc<<1 ^ polynomial
			} else {
				crc <<= 1
			}
		}
	}
	return crc
}

// CRC8SMBus computes the SMBus PEC / CRC-8-ATM: polynomial 0x07, init 0x00.
func CRC8SMBus(data []byte) byte { return CRC8(data, 0x07, 0x00) }

// CRC8TMC computes the Trinamic UART datagram CRC-8: polynomial 0x07, init
// 0x00, each byte fed LSB first.
func CRC8TMC(data []byte) byte {
	var crc byte
	for _, b := range data {
		for i := 0; i < 8; i++ {
			if (crc>>7)^(b&1) != 0 {
				crc = crc<<1 ^ 0x07
			} else {
				crc <<= 1
			}
			b >>= 1
		}
	}
	return crc
}

// CRC16Modbus computes CRC-16/MODBUS: reflected polynomial 0xA001, init
// 0xFFFF, no final XOR (transmitted low byte first).
func CRC16Modbus(data []byte) uint16 {
	crc := uint16(0xFFFF)
	for _, b := range data {
		crc ^= uint16(b)
		for i := 0; i < 8; i++ {
			if crc&1 != 0 {
				crc = crc>>1 ^ 0xA001
			} else {
				crc >>= 1
			}
		}
	}
	return crc
}
