package it.uhde.periph.chips.light;

import it.uhde.periph.connection.Connection;

import java.io.IOException;

/**
 * VEML6070 — UVA light sensor (Vishay), minimal driver.
 *
 * <p>The chip has no register pointer: one 8-bit command byte is written to address 0x38, and
 * the 16-bit UV value is read as two single bytes, the MSB from address 0x39 and the LSB from
 * address 0x38. The driver therefore takes two plain {@link Connection}s on the same bus.
 *
 * <h2>Configuration defaults</h2>
 * <ul>
 *   <li>Nothing is written at construction; {@link #init()} writes the command 0x06</li>
 *   <li>Integration time 1T, shutdown off, ACK output off</li>
 *   <li>{@link #readUva()} does not block: wait at least the refresh time (125 ms at 1T with
 *       RSET = 300 kΩ) between samples</li>
 * </ul>
 */
public class Veml6070Minimal {

    /** Address of the command register and the LSB read. */
    public static final int ADDRESS = 0x38;
    /** Address of the MSB read (never written). */
    public static final int ADDRESS_MSB = 0x39;
    /** SMBus Alert Response Address. */
    public static final int ADDRESS_ARA = 0x18;

    protected static final int CMD_DEFAULT = 0x06;
    protected static final int CMD_RESERVED = 0x02;
    protected static final int BIT_SD = 0x01;
    protected static final int BIT_ACK_THD = 0x10;
    protected static final int BIT_ACK = 0x20;
    protected static final int IT_SHIFT = 2;
    protected static final int IT_MASK = 0x0C;

    protected final Connection connection;
    protected final Connection connectionMsb;
    protected int command = CMD_DEFAULT;

    /**
     * Create the driver; does no bus access.
     *
     * @param connection    I²C connection bound to 0x38 (command write and LSB read)
     * @param connectionMsb I²C connection bound to 0x39 (MSB read only)
     */
    public Veml6070Minimal(Connection connection, Connection connectionMsb) {
        this.connection = connection;
        this.connectionMsb = connectionMsb;
    }

    protected void writeCommand(int cmd) throws IOException {
        cmd = (cmd & 0x3D) | CMD_RESERVED; // bits 7:6 = 0, bit 1 = 1
        connection.write(new byte[]{(byte) cmd});
        command = cmd;
    }

    /**
     * Write the default command 0x06 (1T, running, ACK off) to address 0x38.
     *
     * @throws IOException on bus error
     */
    public void init() throws IOException {
        writeCommand(CMD_DEFAULT);
    }

    /**
     * Read the 16-bit UVA value (MSB from 0x39, then LSB from 0x38).
     *
     * @return UV value in steps, 0–65535
     * @throws IOException on bus error
     */
    public int readUva() throws IOException {
        int msb = connectionMsb.read(1)[0] & 0xFF;
        int lsb = connection.read(1)[0] & 0xFF;
        return (msb << 8) | lsb;
    }
}
