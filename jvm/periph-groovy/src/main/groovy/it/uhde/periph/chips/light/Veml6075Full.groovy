package it.uhde.periph.chips.light
import groovy.transform.CompileStatic

import it.uhde.periph.connection.RegisterConnection
import java.io.IOException
/**
 * VEML6075 full interface — extends {@link Veml6075Minimal} with the single channels, the
 * compensation channels, irradiance, integration time, the high-dynamic setting, shutdown,
 * active-force mode and trigger, the UV-index coefficients and the device ID.
 *
 * <p>UV_CONF fields are changed by read-modify-write; the reserved bits and UV_TRIG are
 * written as 0.
 */
@CompileStatic
class Veml6075Full extends Veml6075Minimal {

    private static final int UV_IT_MASK = 0x0070
    private static final int HD = 0x0008
    private static final int UV_TRIG = 0x0004
    private static final int UV_AF = 0x0002
    private static final int SD = 0x0001
    private static final int CONF_MASK = 0x007F
    /** Integration times in ms, indexed by UV_IT (codes 5–7 are reserved). */
    private static final int[] IT_MS = [50, 100, 200, 400, 800] as int[]
    /** Datasheet responsivity at 50 ms in counts per µW/cm². */
    private static final double UVA_RESPONSIVITY = 0.93
    private static final double UVB_RESPONSIVITY = 2.1
    private static final double RESPONSIVITY_IT_MS = 50.0
    /** 1 µW/cm² = 0.01 W/m². */
    private static final double UW_CM2_TO_W_M2 = 0.01
    /**
     * Construct the driver and run the initialization sequence (see {@link Veml6075Minimal}).
     *
     * @param connection I²C register connection bound to the device (0x10)
     * @throws IOException on bus error or an unexpected ID
     */
    public Veml6075Full(RegisterConnection connection) throws IOException {
        super(connection)
    }

    private void updateConf(int mask, int value) throws IOException {
        int conf = readWord(REG_UV_CONF) & CONF_MASK & ~UV_TRIG
        writeWord(REG_UV_CONF, (conf & ~mask) | (value & mask))
    }

    private double irradiance(int counts, double responsivity) {
        double perUwCm2 = responsivity * itMs / RESPONSIVITY_IT_MS
        return counts / perUwCm2 * UW_CM2_TO_W_M2
    }

    /**
     * Read the raw UVA output.
     *
     * @return UVA_DATA counts (0–65535)
     * @throws IOException on bus error
     */
    public int readUva() throws IOException {
        return readWord(REG_UVA_DATA)
    }

    /**
     * Read the raw UVB output.
     *
     * @return UVB_DATA counts (0–65535)
     * @throws IOException on bus error
     */
    public int readUvb() throws IOException {
        return readWord(REG_UVB_DATA)
    }

    /**
     * Read the two compensation channels.
     *
     * @return {@code {uvcomp1, uvcomp2}} counts — visible and infrared response
     * @throws IOException on bus error
     */
    public int[] readComp() throws IOException {
        return [readWord(REG_UVCOMP1_DATA), readWord(REG_UVCOMP2_DATA)] as int[]
    }

    /**
     * Read the four raw data channels.
     *
     * @return UVA, UVB, UVcomp1 and UVcomp2 counts
     * @throws IOException on bus error
     */
    public Channels readAll() throws IOException {
        return readChannels()
    }

    /**
     * Read the compensated UV index.
     *
     * @return dimensionless UV index
     * @throws IOException on bus error
     */
    public double readUvIndex() throws IOException {
        return uvIndex(readChannels())
    }

    /**
     * Read the UVA irradiance from the datasheet responsivity (0.93 counts per µW/cm² at
     * 50 ms, scaled by the integration time); not compensated.
     *
     * @return irradiance in W/m²
     * @throws IOException on bus error
     */
    public double readUvaIrradiance() throws IOException {
        return irradiance(readUva(), UVA_RESPONSIVITY)
    }

    /**
     * Read the UVB irradiance from the datasheet responsivity (2.1 counts per µW/cm² at
     * 50 ms, scaled by the integration time); not compensated.
     *
     * @return irradiance in W/m²
     * @throws IOException on bus error
     */
    public double readUvbIrradiance() throws IOException {
        return irradiance(readUvb(), UVB_RESPONSIVITY)
    }

    /**
     * Set the integration time (UV_IT). Wait one integration time before the next read.
     *
     * @param milliseconds 50, 100, 200, 400 or 800
     * @throws IllegalArgumentException for other values
     * @throws IOException on bus error
     */
    public void setIntegrationTime(int milliseconds) throws IOException {
        for (int code = 0; code < IT_MS.length; code++) {
            if (IT_MS[code] == milliseconds) {
                updateConf(UV_IT_MASK, (code << 4) as int)
                itMs = milliseconds
                return
            }
        }
        throw new IllegalArgumentException("milliseconds must be 50, 100, 200, 400 or 800")
    }

    /**
     * Read the integration time (UV_IT).
     *
     * @return 50, 100, 200, 400 or 800 ms
     * @throws IOException on bus error or a reserved UV_IT code
     */
    public int getIntegrationTime() throws IOException {
        int code = (readWord(REG_UV_CONF) & UV_IT_MASK) >> 4
        if (code >= IT_MS.length) {
            throw new IOException("VEML6075: UV_IT holds a reserved code")
        }
        itMs = IT_MS[code]
        return itMs
    }

    /**
     * Select the high ({@code true}) or normal ({@code false}) dynamic setting (HD).
     *
     * @param on true for the high dynamic setting
     * @throws IOException on bus error
     */
    public void setHighDynamic(boolean on) throws IOException {
        updateConf(HD, on ? HD : 0)
    }

    /**
     * Power the sensor on (SD = 0); wait one integration time before reading.
     *
     * @throws IOException on bus error
     */
    public void powerOn() throws IOException {
        updateConf(SD, 0)
    }

    /**
     * Shut the sensor down (SD = 1, 0.8 µA); the last results are kept.
     *
     * @throws IOException on bus error
     */
    public void shutdown() throws IOException {
        updateConf(SD, SD)
    }

    /**
     * Select active-force mode ({@code true}, measure only on trigger) or continuous mode (UV_AF).
     *
     * @param on true for active-force mode
     * @throws IOException on bus error
     */
    public void setActiveForce(boolean on) throws IOException {
        updateConf(UV_AF, on ? UV_AF : 0)
    }

    /**
     * Trigger one measurement in active-force mode (UV_TRIG = 1, cleared by the chip), wait
     * one integration time and read the four channels.
     *
     * @return UVA, UVB, UVcomp1 and UVcomp2 counts
     * @throws IOException on bus error
     */
    public Channels trigger() throws IOException {
        updateConf(UV_TRIG, UV_TRIG)
        sleepMeasurement(itMs)
        return readChannels()
    }

    /**
     * Override the UV-index coefficients; the responses apply at 100 ms and are scaled to the
     * current integration time.
     *
     * @param a           UVcomp1 weight in the UVA compensation (default 2.22)
     * @param b           UVcomp2 weight in the UVA compensation (default 1.33)
     * @param c           UVcomp1 weight in the UVB compensation (default 2.95)
     * @param d           UVcomp2 weight in the UVB compensation (default 1.74)
     * @param uvaResponse UV index per compensated UVA count (default 0.001461)
     * @param uvbResponse UV index per compensated UVB count (default 0.002591)
     */
    public void setCompensationCoefficients(double a, double b, double c, double d,
                                            double uvaResponse, double uvbResponse) {
        this.a = a
        this.b = b
        this.c = c
        this.d = d
        this.uvaResponse = uvaResponse
        this.uvbResponse = uvbResponse
    }

    /**
     * Read the ID register.
     *
     * @return the full ID word (low byte 0x26; the high byte carries the company code,
     *         slave-address bits and version code)
     * @throws IOException on bus error
     */
    public int deviceId() throws IOException {
        return readWord(REG_ID)
    }
}
