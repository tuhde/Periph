package it.uhde.periph.chips.humidity

import groovy.transform.CompileStatic
import it.uhde.periph.connection.Connection

/**
 * HDC1080 — low-power digital humidity and temperature sensor (Texas Instruments), minimal driver.
 *
 * <p>{@link #init()} writes the configuration 0x1000 (14-bit T and RH, sequence mode, heater off).
 * Each {@link #read()} triggers one sequence measurement (pointer 0x00), polls the NACKed read
 * header (timeout 50 ms) and converts the temperature and humidity words. I²C address 0x40 (fixed).
 *
 * <h2>Configuration defaults</h2>
 * <ul>
 *   <li>Nothing is written at construction</li>
 *   <li>14-bit temperature and humidity, sequence mode (temperature first), heater off</li>
 * </ul>
 *
 * <p>The HDC1080 shares the HDC1008 register map and measurement sequence, so it reuses the
 * HDC1008 driver.
 */
@CompileStatic
class HDC1080Minimal extends HDC1008Minimal {

    protected static final int REG_MANUFACTURER_ID = 0xFE
    protected static final int REG_DEVICE_ID   = 0xFF

    /**
     * Create the driver; does no bus access.
     *
     * @param connection plain I²C connection bound to 0x40
     */
    HDC1080Minimal(Connection connection) {
        super(connection)
    }

    @Override
    protected String chipName() {
        return 'HDC1080'
    }
}
