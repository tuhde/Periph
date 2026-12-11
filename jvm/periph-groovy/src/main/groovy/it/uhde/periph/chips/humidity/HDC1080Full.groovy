package it.uhde.periph.chips.humidity

import groovy.transform.CompileStatic
import it.uhde.periph.connection.Connection
import java.io.IOException

/**
 * HDC1080 full driver — single values, resolution, heater, battery flag, serial ID and the
 * manufacturer/device ID registers. Extends {@link HDC10xxFull}, the full
 * interface shared with the HDC1008.
 */
@CompileStatic
class HDC1080Full extends HDC10xxFull {

    /**
     * Create the driver; does no bus access.
     *
     * @param connection plain I²C connection bound to 0x40
     */
    HDC1080Full(Connection connection) {
        super(connection)
    }

    @Override
    protected String chipName() {
        return 'HDC1080'
    }

    private int readWord(int reg) {
        connection.write([(byte) reg] as byte[])
        byte[] d = connection.read(2)
        return ((d[0] & 0xFF) << 8) | (d[1] & 0xFF)
    }

    /**
     * Read the manufacturer ID register 0xFE.
     *
     * @return 0x5449 for Texas Instruments
     * @throws IOException on bus error
     */
    int manufacturerId() {
        return readWord(0xFE)
    }

    /**
     * Read the device ID register 0xFF.
     *
     * @return 0x1050 for the HDC1080
     * @throws IOException on bus error
     */
    int deviceId() {
        return readWord(0xFF)
    }
}
