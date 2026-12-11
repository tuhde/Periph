package it.uhde.periph.connection;

/**
 * Shared CRC routines used by chip drivers and connections.
 *
 * <ul>
 *   <li>{@link #crc8(byte[], int, int, int, int)}: CRC-8, MSB first, no reflection, no final XOR.
 *       Polynomial 0x31 with init 0xFF is the Sensirion CRC; init 0x00 is the Si7021 / HTU21D-F /
 *       HTU31D variant.</li>
 *   <li>{@link #crc8Smbus(int...)}: SMBus PEC / CRC-8-ATM (polynomial 0x07, init 0x00).</li>
 *   <li>{@link #crc8Tmc(byte[], int)}: the Trinamic UART datagram CRC (polynomial 0x07, init
 *       0x00, each byte fed LSB first).</li>
 *   <li>{@link #crc16Modbus(byte[], int, int)}: CRC-16/MODBUS (reflected polynomial 0xA001,
 *       init 0xFFFF).</li>
 * </ul>
 */
public final class Crc {
    private Crc() {}

    /**
     * CRC-8, MSB first, no reflection, no final XOR.
     *
     * @param data       bytes to check
     * @param off        first byte
     * @param len        number of bytes
     * @param polynomial generator polynomial without the x^8 term
     * @param init       initial value (or the running CRC when chaining)
     * @return the CRC, 0–255 ({0xBE, 0xEF} with 0x31 / 0xFF gives 0x92)
     */
    public static int crc8(byte[] data, int off, int len, int polynomial, int init) {
        int crc = init & 0xFF;
        for (int i = off; i < off + len; i++) {
            crc ^= data[i] & 0xFF;
            for (int k = 0; k < 8; k++) {
                crc = (crc & 0x80) != 0 ? ((crc << 1) ^ polynomial) & 0xFF : (crc << 1) & 0xFF;
            }
        }
        return crc;
    }

    /**
     * SMBus PEC: CRC-8 with polynomial 0x07, continuing from a running CRC.
     *
     * @param data bytes to check
     * @param init running CRC (0 to start)
     * @return the PEC byte, 0–255
     */
    public static int crc8Smbus(byte[] data, int init) {
        return crc8(data, 0, data.length, 0x07, init);
    }

    /**
     * SMBus PEC: CRC-8 with polynomial 0x07, init 0x00, over byte values.
     *
     * @param data byte values (only the low 8 bits are used)
     * @return the PEC byte, 0–255
     */
    public static int crc8Smbus(int... data) {
        byte[] b = new byte[data.length];
        for (int i = 0; i < data.length; i++) b[i] = (byte) data[i];
        return crc8(b, 0, b.length, 0x07, 0x00);
    }

    /**
     * Trinamic UART CRC-8: polynomial 0x07, init 0x00, each byte fed LSB first.
     *
     * @param data datagram bytes
     * @param len  number of leading bytes covered by the CRC
     * @return the CRC byte, 0–255
     */
    public static int crc8Tmc(byte[] data, int len) {
        int crc = 0;
        for (int i = 0; i < len; i++) {
            int b = data[i] & 0xFF;
            for (int k = 0; k < 8; k++) {
                if ((((crc >> 7) ^ b) & 1) != 0) crc = ((crc << 1) ^ 0x07) & 0xFF;
                else crc = (crc << 1) & 0xFF;
                b >>= 1;
            }
        }
        return crc;
    }

    /**
     * CRC-16/MODBUS: reflected polynomial 0xA001, init 0xFFFF, no final XOR.
     *
     * @param data bytes to check
     * @param off  first byte
     * @param len  number of bytes
     * @return the 16-bit CRC (transmitted low byte first)
     */
    public static int crc16Modbus(byte[] data, int off, int len) {
        int crc = 0xFFFF;
        for (int i = off; i < off + len; i++) {
            crc ^= data[i] & 0xFF;
            for (int k = 0; k < 8; k++) {
                crc = (crc & 1) != 0 ? (crc >>> 1) ^ 0xA001 : crc >>> 1;
            }
        }
        return crc;
    }
}
