package it.uhde.periph.chips.pressure;

import it.uhde.periph.connection.Connection;

/**
 * MS5611 — barometric pressure sensor (TE Connectivity), minimal driver.
 *
 * <p>Shares the command set, PROM layout and CRC-4 of the MS5607; only the compensation
 * constants differ.
 */
public class Ms5611Minimal extends Ms5607Minimal {

    /**
     * Create the driver; does no bus access.
     *
     * @param connection I²C connection bound to 0x77 (or 0x76 with CSB high)
     */
    public Ms5611Minimal(Connection connection) {
        super(connection);
    }

    @Override
    protected String chipName() {
        return "MS5611";
    }

    @Override
    protected long[] params() {
        return new long[]{16, 15, 5, 2, 5, 4, 7, 1, 11, 2};
    }
}
