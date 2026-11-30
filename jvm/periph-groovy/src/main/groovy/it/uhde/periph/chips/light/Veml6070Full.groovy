package it.uhde.periph.chips.light

import groovy.transform.CompileStatic
import it.uhde.periph.connection.Connection
import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin

import java.io.IOException
import java.util.function.IntConsumer

/**
 * VEML6070 — full driver: integration time, shutdown, the ACK (alert) output with its 102/145-step
 * threshold, irradiance and refresh-time conversions for a given RSET, and the interrupt API built
 * on the I²C Alert Response Address (0x18). Extends {@link Veml6070Minimal}.
 *
 * <p>The command register cannot be read back; the driver keeps a shadow copy ({@link #command()}).
 */
@CompileStatic
class Veml6070Full extends Veml6070Minimal {

    private static final double[] INTEGRATION_TIMES = [0.5d, 1.0d, 2.0d, 4.0d] as double[]

    private final Connection ara
    private volatile IntConsumer callback
    private InputPin intPin
    private volatile boolean polling = false
    private Thread pollThread
    /** Fixed handler instance so offEdge() removes exactly what onEdge() registered. */
    private final EdgeHandler edgeHandler = { -> handleEdge() } as EdgeHandler

    /**
     * Create the driver; does no bus access.
     *
     * @param connection    I²C connection bound to 0x38
     * @param connectionMsb I²C connection bound to 0x39
     * @param ara           I²C connection bound to the Alert Response Address 0x18, or {@code null};
     *                      {@link #pollInterrupt()} needs it
     */
    Veml6070Full(Connection connection, Connection connectionMsb, Connection ara = null) {
        super(connection, connectionMsb)
        this.ara = ara
    }

    /**
     * Clear a pending ACK (one ARA read, if an ARA connection was given; a NACK is ignored), then
     * write 0x06.
     *
     * @throws IOException on bus error writing the command
     */
    @Override
    void init() throws IOException {
        if (ara != null) {
            try {
                ara.read(1)
            } catch (IOException ignored) {
                // no device was alerting: the ARA read is not acknowledged
            }
        }
        super.init()
    }

    /**
     * Refresh time for the current integration time and an RSET value.
     *
     * @param rsetKohm RSET resistor in kΩ (300 by default)
     * @return seconds (1T = RSET / 2.4 ms: 300 kΩ → 0.125 s)
     * @throws IllegalArgumentException if rsetKohm is not positive
     */
    double refreshTime(double rsetKohm = 300.0d) {
        if (!(rsetKohm > 0)) throw new IllegalArgumentException('rsetKohm must be > 0')
        return rsetKohm / 2.4d * getIntegrationTime() / 1000.0d
    }

    /**
     * Read the UVA value and convert it to irradiance: 5 µW/cm² per step (0.05 W/m²) at
     * RSET = 240 kΩ, 1T (refresh 100 ms), scaled inversely with the refresh time (inferred from
     * the datasheet; needs confirmation on hardware).
     *
     * @param rsetKohm RSET resistor in kΩ (300 by default)
     * @return UVA irradiance in W/m²
     * @throws IOException on bus error
     */
    double readIrradiance(double rsetKohm = 300.0d) throws IOException {
        double refreshMs = refreshTime(rsetKohm) * 1000.0d
        return readUva() * 0.05d * (100.0d / refreshMs)
    }

    /**
     * Set the integration time ({@code IT} bits).
     *
     * @param factor 0.5, 1, 2 or 4
     * @throws IllegalArgumentException for any other factor
     * @throws IOException on bus error
     */
    void setIntegrationTime(double factor) throws IOException {
        for (int code = 0; code < INTEGRATION_TIMES.length; code++) {
            if (INTEGRATION_TIMES[code] == factor) {
                writeCommand((commandByte & ~IT_MASK) | (code << IT_SHIFT))
                return
            }
        }
        throw new IllegalArgumentException('integration time factor must be 0.5, 1, 2 or 4')
    }

    /**
     * @return the integration time factor (0.5, 1, 2 or 4) from the shadow command
     */
    double getIntegrationTime() {
        return INTEGRATION_TIMES[(commandByte & IT_MASK) >> IT_SHIFT]
    }

    /**
     * Enter the 1 µA shutdown mode ({@code SD} = 1).
     *
     * @throws IOException on bus error
     */
    void shutdown() throws IOException {
        writeCommand(commandByte | BIT_SD)
    }

    /**
     * Leave shutdown ({@code SD} = 0); wait one refresh time before reading.
     *
     * @throws IOException on bus error
     */
    void wake() throws IOException {
        writeCommand(commandByte & ~BIT_SD)
    }

    /**
     * Configure the ACK (alert) output.
     *
     * @param enabled        {@code true} to enable ACK activity
     * @param thresholdSteps 102 or 145 ({@code ACK_THD}), 102 by default
     * @throws IllegalArgumentException for another threshold
     * @throws IOException on bus error
     */
    void setAck(boolean enabled, int thresholdSteps = 102) throws IOException {
        if (thresholdSteps != 102 && thresholdSteps != 145) {
            throw new IllegalArgumentException('thresholdSteps must be 102 or 145')
        }
        int cmd = commandByte & ~(BIT_ACK | BIT_ACK_THD)
        if (enabled) cmd |= BIT_ACK
        if (thresholdSteps == 145) cmd |= BIT_ACK_THD
        writeCommand(cmd)
    }

    /**
     * @return the last written command byte (the chip has no read-back; 0x06 after {@link #init()})
     */
    int command() {
        return commandByte
    }

    /**
     * Subscribe to ACK assertions using {@code connection.intPin()} (falling edge on the ACK line),
     * or a 5&nbsp;ms thread polling the ARA if no pin is wired.
     *
     * @param callback called with 1 when the sensor asserted ACK
     * @throws UnsupportedOperationException if there is neither an INT pin nor an ARA connection
     */
    void onInterrupt(IntConsumer callback) {
        onInterrupt(callback, connection.intPin())
    }

    /**
     * Subscribe to ACK assertions, overriding which {@link InputPin} delivers edges. On an edge
     * the ARA is read (when available) to release the line.
     *
     * @param callback called with 1 when the sensor asserted ACK
     * @param pin      ACK-line pin to arm, or {@code null} for the 5&nbsp;ms ARA polling fallback
     * @throws UnsupportedOperationException if pin is null and there is no ARA connection
     */
    void onInterrupt(IntConsumer callback, InputPin pin) {
        if (pin == null && ara == null) {
            throw new UnsupportedOperationException('VEML6070 interrupts need an ACK pin or an ARA connection')
        }
        offInterrupt()
        this.callback = callback
        if (pin != null) {
            intPin = pin
            pin.onEdge(edgeHandler, EdgeTrigger.FALLING)
        } else {
            polling = true
            pollThread = new Thread({ ->
                while (polling) {
                    handleEdge()
                    try {
                        Thread.sleep(5)
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt()
                        break
                    }
                }
            } as Runnable, 'veml6070-poll')
            pollThread.daemon = true
            pollThread.start()
        }
    }

    /** Unsubscribe and stop delivery. */
    void offInterrupt() {
        callback = null
        if (intPin != null) {
            intPin.offEdge(edgeHandler)
            intPin = null
        }
        polling = false
        if (pollThread != null) {
            pollThread.interrupt()
            pollThread = null
        }
    }

    private void handleEdge() {
        int status = ara != null ? pollInterrupt() : 1
        IntConsumer cb = callback
        if (status != 0 && cb != null) cb.accept(status)
    }

    /**
     * Read the Alert Response Address once; this releases ACK.
     *
     * @return 1 if a device acknowledged the read (the VEML6070 was alerting), 0 otherwise
     * @throws UnsupportedOperationException if no ARA connection was given
     */
    int pollInterrupt() {
        if (ara == null) {
            throw new UnsupportedOperationException('pollInterrupt needs an ARA connection (address 0x18)')
        }
        try {
            ara.read(1)
            return 1
        } catch (IOException ignored) {
            return 0
        }
    }

    /**
     * Enable the ACK output with a threshold ({@code setAck(true, thresholdSteps)}).
     *
     * @param thresholdSteps 102 or 145, 102 by default
     * @throws IOException on bus error
     */
    void enableInterrupt(int thresholdSteps = 102) throws IOException {
        setAck(true, thresholdSteps)
    }

    /**
     * Disable the ACK output ({@code ACK} = 0; the threshold bit is kept).
     *
     * @throws IOException on bus error
     */
    void disableInterrupt() throws IOException {
        writeCommand(commandByte & ~BIT_ACK)
    }
}
