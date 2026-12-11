package it.uhde.periph.chips.pressure

import groovy.transform.CompileStatic
import it.uhde.periph.connection.Connection

/**
 * MS5611 — barometric pressure sensor (TE Connectivity), minimal driver.
 *
 * Shares the command set, PROM layout and CRC-4 of the MS5607; only the compensation constants differ.
 */
@CompileStatic
class Ms5611Minimal extends Ms5607Minimal {

    Ms5611Minimal(Connection connection) {
        super(connection)
    }

    @Override
    protected String chipName() {
        return "MS5611"
    }

    @Override
    protected long[] params() {
        return [16, 15, 5, 2, 5, 4, 7, 1, 11, 2] as long[]
    }
}
