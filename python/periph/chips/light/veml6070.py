try:
    import threading as _threading
    import sys as _sys
    _LINUX = _sys.platform == 'linux'
except ImportError:  # MicroPython / CircuitPython
    _threading = None
    _LINUX = False


class VEML6070Minimal:
    """VEML6070 UVA light sensor (Vishay) — minimal interface.

    The chip has no register pointer: one 8-bit command byte is written to
    address 0x38, and the 16-bit UV value is read as two single bytes, the MSB
    from address 0x39 and the LSB from address 0x38. The driver therefore
    takes two plain I²C connections on the same bus.

    init() writes the command 0x06 (integration time 1T, running, ACK output
    off). read_uva() does not block: the caller waits at least the refresh
    time (125 ms at 1T with RSET = 300 kΩ) between samples.

    The constructor does not touch the bus.

    Args:
        connection: I²C connection at address 0x38 (command write and LSB read).
        connection_msb: I²C connection at address 0x39 (MSB read only; never written).
    """

    ADDRESS = 0x38
    ADDRESS_MSB = 0x39
    ADDRESS_ARA = 0x18

    _CMD_DEFAULT = 0x06  # IT = 1T, reserved bit 1 = 1, SD = 0, ACK = 0
    _CMD_RESERVED = 0x02
    _BIT_SD = 0x01
    _BIT_ACK_THD = 0x10
    _BIT_ACK = 0x20
    _IT_SHIFT = 2
    _IT_MASK = 0x0C

    def __init__(self, connection, connection_msb):
        self._connection = connection
        self._connection_msb = connection_msb
        self._command = self._CMD_DEFAULT

    def _write_command(self, cmd):
        cmd = (cmd & 0x3D) | self._CMD_RESERVED  # bits 7:6 = 0, bit 1 = 1
        self._connection.write(bytes([cmd]))
        self._command = cmd

    def init(self):
        """Write the default command 0x06 (1T, running, ACK off) to address 0x38."""
        self._write_command(self._CMD_DEFAULT)

    def read_uva(self):
        """Read the 16-bit UVA value (MSB from 0x39, then LSB from 0x38).

        Returns:
            int: UV value in steps, 0-65535.
        """
        msb = bytes(self._connection_msb.read(1))[0]
        lsb = bytes(self._connection.read(1))[0]
        return (msb << 8) | lsb


class VEML6070Full(VEML6070Minimal):
    """VEML6070 full interface — integration time, shutdown, ACK output, irradiance.

    Extends VEML6070Minimal with the integration time (½T, 1T, 2T, 4T), the
    software shutdown, the ACK (alert) output with its 102/145-step threshold,
    the irradiance and refresh-time conversions for a given RSET, and the
    interrupt API built on the I²C Alert Response Address (0x18).

    The command register cannot be read back; the driver keeps a shadow copy
    of the last written byte (command()).

    Args:
        connection: I²C connection at address 0x38 (command write and LSB read).
        connection_msb: I²C connection at address 0x39 (MSB read only).
        ara_connection: Optional I²C connection at the Alert Response Address
            0x18. Required by poll_interrupt(); without it, poll_interrupt()
            raises NotImplementedError and the ACK pin must be watched as a GPIO.
    """

    INTEGRATION_TIMES = (0.5, 1, 2, 4)
    THRESHOLDS = (102, 145)

    def __init__(self, connection, connection_msb, ara_connection=None):
        super().__init__(connection, connection_msb)
        self._ara = ara_connection
        self._callback = None
        self._int_pin_used = None
        self._poll_stop = True
        self._poll_thread = None

    def init(self):
        """Clear a pending ACK (one ARA read, if an ARA connection was given), then write 0x06."""
        if self._ara is not None:
            try:
                self._ara.read(1)
            except OSError:
                pass  # no device was alerting: the ARA read is not acknowledged
        super().init()

    # -- conversions ----------------------------------------------------------

    def refresh_time(self, rset_kohm=300):
        """Refresh (integration) time for the current IT and an RSET value.

        Args:
            rset_kohm: RSET resistor in kΩ (board-specific, 300 by default).

        Returns:
            float: Seconds (1T = RSET / 2.4 ms: 300 kΩ -> 0.125 s).
        """
        if rset_kohm <= 0:
            raise ValueError('rset_kohm must be > 0')
        return rset_kohm / 2.4 * self.get_integration_time() / 1000.0

    def read_irradiance(self, rset_kohm=300):
        """Read the UVA value and convert it to irradiance.

        Uses the datasheet sensitivity of 5 µW/cm² per step (0.05 W/m²) at
        RSET = 240 kΩ, 1T (refresh 100 ms), scaled inversely with the refresh
        time; the scaling is inferred from the datasheet and needs confirmation
        on hardware.

        Args:
            rset_kohm: RSET resistor in kΩ (300 by default).

        Returns:
            float: UVA irradiance in W/m².
        """
        refresh_ms = self.refresh_time(rset_kohm) * 1000.0
        return self.read_uva() * 0.05 * (100.0 / refresh_ms)

    # -- configuration --------------------------------------------------------

    def set_integration_time(self, factor):
        """Set the integration time (IT bits).

        Args:
            factor: 0.5, 1, 2 or 4 (multiple of the RSET-defined time T).

        Raises:
            ValueError: If factor is not one of 0.5, 1, 2, 4.
        """
        if factor not in self.INTEGRATION_TIMES:
            raise ValueError('integration time factor must be 0.5, 1, 2 or 4')
        code = self.INTEGRATION_TIMES.index(factor)
        self._write_command((self._command & ~self._IT_MASK) | (code << self._IT_SHIFT))

    def get_integration_time(self):
        """Return the integration time factor from the shadow command.

        Returns:
            float: 0.5, 1, 2 or 4.
        """
        return float(self.INTEGRATION_TIMES[(self._command & self._IT_MASK) >> self._IT_SHIFT])

    def shutdown(self):
        """Enter the 1 µA shutdown mode (SD = 1)."""
        self._write_command(self._command | self._BIT_SD)

    def wake(self):
        """Leave shutdown (SD = 0); wait one refresh time before reading."""
        self._write_command(self._command & ~self._BIT_SD)

    def set_ack(self, enabled, threshold_steps=102):
        """Configure the ACK (alert) output.

        Args:
            enabled: True to enable ACK activity.
            threshold_steps: 102 or 145 (ACK_THD).

        Raises:
            ValueError: If threshold_steps is not 102 or 145.
        """
        if threshold_steps not in self.THRESHOLDS:
            raise ValueError('threshold_steps must be 102 or 145')
        cmd = self._command & ~(self._BIT_ACK | self._BIT_ACK_THD)
        if enabled:
            cmd |= self._BIT_ACK
        if threshold_steps == 145:
            cmd |= self._BIT_ACK_THD
        self._write_command(cmd)

    def command(self):
        """Return the last written command byte (the chip has no read-back).

        Returns:
            int: Command byte, 0x06 after init().
        """
        return self._command

    # -- interrupts -----------------------------------------------------------

    def on_interrupt(self, callback, int_pin=None):
        """Subscribe to ACK assertions.

        Delivery: if int_pin is given (the ACK line, falling edge) it is used;
        otherwise connection.int_pin, or a 5 ms polling thread on Linux when an
        ARA connection exists. On an edge the handler reads the ARA (when
        available) to release the line.

        Args:
            callback: Callable(status: int) — called with 1 when the sensor
                asserted ACK.
            int_pin: Optional InputPin wired to ACK, overriding connection.int_pin.

        Raises:
            NotImplementedError: If there is neither an INT pin nor (on Linux)
                an ARA connection to poll.
        """
        pin = int_pin if int_pin is not None else getattr(self._connection, 'int_pin', None)
        if pin is None and not (_LINUX and self._ara is not None):
            raise NotImplementedError('VEML6070 interrupts need an ACK pin or an ARA connection')
        self._callback = callback
        self._int_pin_used = pin
        if pin is not None:
            from periph.connection.input_pin import InputPin
            pin.on_edge(self._int_handler, InputPin.FALLING)
        else:
            self._poll_stop = False
            self._poll_thread = _threading.Thread(target=self._poll_loop, daemon=True)
            self._poll_thread.start()

    def off_interrupt(self):
        """Unsubscribe and stop delivery."""
        if self._int_pin_used is not None:
            self._int_pin_used.off_edge(self._int_handler)
            self._int_pin_used = None
        self._poll_stop = True
        self._callback = None

    def _int_handler(self):
        status = self.poll_interrupt() if self._ara is not None else 1
        if status and self._callback:
            self._callback(status)

    def _poll_loop(self):
        import time
        while not self._poll_stop:
            self._int_handler()
            time.sleep(0.005)

    def poll_interrupt(self):
        """Read the Alert Response Address once; this releases ACK.

        Returns:
            int: 1 if a device acknowledged the ARA read (the VEML6070 was
            alerting), 0 otherwise.

        Raises:
            NotImplementedError: If no ARA connection was given.
        """
        if self._ara is None:
            raise NotImplementedError('poll_interrupt needs an ARA connection (address 0x18)')
        try:
            self._ara.read(1)
        except OSError:
            return 0
        return 1

    def enable_interrupt(self, threshold_steps=102):
        """Enable the ACK output with a threshold (set_ack(True, threshold_steps)).

        Args:
            threshold_steps: 102 or 145.

        Raises:
            ValueError: If threshold_steps is not 102 or 145.
        """
        self.set_ack(True, threshold_steps)

    def disable_interrupt(self):
        """Disable the ACK output (ACK = 0; the threshold bit is kept)."""
        self._write_command(self._command & ~self._BIT_ACK)
