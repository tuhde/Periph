"""SX1272 / SX1273 LoRa transceiver driver (Semtech, 860-1020 MHz).

LoRa mode only; the FSK/OOK modem is not driven. The SX1272 register layout
differs from the SX1276 used by the RFM9x modules, so this driver shares no
code with `rfm9x.py`.

The driver is built around a `_SX1272Base` class that owns all register logic.
Two thin variant subclasses (`SX1272Minimal`, `SX1273Minimal`) supply the
maximum spreading factor. Minimal exposes the primary use case (send and
receive at a fixed frequency); Full adds the complete LoRa configuration,
hardware reset, channel activity detection, RSSI/SNR and the DIO0 interrupt.
Full-only functionality is re-exposed publicly by `_SX1272FullMixin`, so Minimal
instances never see it.

The SPI address byte has the write bit in bit 7 (1 = write), the reverse of the
RegisterConnection convention, so the driver takes a plain SPI connection and
builds the address byte itself.

Regulation: the default +17 dBm exceeds what some bands allow (for example
14 dBm ERP in most of the EU 863-870 MHz band). The user is responsible for
the transmit power and duty cycle. Which of the RFO and PA_BOOST pins reaches
the antenna depends on the board; the wrong choice gives very short range
without an error (see `pa_boost`).
"""

import time

SOURCE_RX_TIMEOUT        = 0x80
SOURCE_RX_DONE           = 0x40
SOURCE_PAYLOAD_CRC_ERROR = 0x20
SOURCE_VALID_HEADER      = 0x10
SOURCE_TX_DONE           = 0x08
SOURCE_CAD_DONE          = 0x04
SOURCE_FHSS_CHANGE_CH    = 0x02
SOURCE_CAD_DETECTED      = 0x01


def _now_ms():
    if hasattr(time, "ticks_ms"):
        return time.ticks_ms()
    return int(time.monotonic() * 1000)


def _elapsed_ms(start):
    if hasattr(time, "ticks_diff"):
        return time.ticks_diff(time.ticks_ms(), start)
    return _now_ms() - start


def _sleep_ms(ms):
    if hasattr(time, "sleep_ms"):
        time.sleep_ms(int(ms))
    else:
        time.sleep(ms / 1000.0)


class _SX1272Base:
    """Base class for SX1272 / SX1273 LoRa transceivers (LoRa mode only).

    Owns all register-level logic. Only the Minimal-stage public API (`send`,
    `receive`) lives here; Full-stage functionality is implemented as private
    methods and re-exposed publicly by `_SX1272FullMixin`.

    Args:
        connection: Configured SPI connection (mode 0, at most 10 MHz) pointing
            at the device.
        frequency_hz: Carrier frequency in Hz (860 MHz to 1020 MHz).
        pa_boost: True if the board wires the antenna to the PA_BOOST pin
            (up to +20 dBm), False for the RFO pin (up to +14 dBm).

    Raises:
        ValueError: If `frequency_hz` is outside 860-1020 MHz.
        OSError: If `RegVersion` does not read 0x22.
    """

    FREQ_MIN_HZ = 860000000
    FREQ_MAX_HZ = 1020000000
    MAX_SF = 12

    _REG_FIFO            = 0x00
    _REG_OP_MODE         = 0x01
    _REG_FRF_MSB         = 0x06
    _REG_FRF_MID         = 0x07
    _REG_FRF_LSB         = 0x08
    _REG_PA_CONFIG       = 0x09
    _REG_OCP             = 0x0B
    _REG_LNA             = 0x0C
    _REG_FIFO_ADDR_PTR   = 0x0D
    _REG_FIFO_TX_BASE    = 0x0E
    _REG_FIFO_RX_BASE    = 0x0F
    _REG_FIFO_RX_CURRENT = 0x10
    _REG_IRQ_FLAGS_MASK  = 0x11
    _REG_IRQ_FLAGS       = 0x12
    _REG_RX_NB_BYTES     = 0x13
    _REG_PKT_SNR         = 0x19
    _REG_PKT_RSSI        = 0x1A
    _REG_RSSI            = 0x1B
    _REG_MODEM_CONFIG_1  = 0x1D
    _REG_MODEM_CONFIG_2  = 0x1E
    _REG_SYMB_TIMEOUT    = 0x1F
    _REG_PREAMBLE_MSB    = 0x20
    _REG_PREAMBLE_LSB    = 0x21
    _REG_PAYLOAD_LENGTH  = 0x22
    _REG_MAX_PAYLOAD_LEN = 0x23
    _REG_HOP_PERIOD      = 0x24
    _REG_DETECT_OPTIMIZE = 0x31
    _REG_INVERT_IQ       = 0x33
    _REG_DETECT_THRESH   = 0x37
    _REG_SYNC_WORD       = 0x39
    _REG_INVERT_IQ2      = 0x3B
    _REG_DIO_MAPPING_1   = 0x40
    _REG_VERSION         = 0x42
    _REG_PA_DAC          = 0x5A

    _EXPECTED_VERSION = 0x22
    _FXOSC = 32000000

    _LORA          = 0x80
    _MODE_SLEEP    = 0x00
    _MODE_STANDBY  = 0x01
    _MODE_TX       = 0x03
    _MODE_RX_CONT  = 0x05
    _MODE_RX_SINGLE = 0x06
    _MODE_CAD      = 0x07

    _DIO0_RX_DONE  = 0x00
    _DIO0_TX_DONE  = 0x40
    _DIO0_CAD_DONE = 0x80

    _reset_pin = None

    def __init__(self, connection, frequency_hz, pa_boost=True):
        self._connection = connection
        self._check_frequency(frequency_hz)
        self._frequency_hz = frequency_hz
        self._pa_boost = pa_boost
        self._rx_pending = False
        self._continuous = False
        if self._reset_pin is not None:
            self._pulse_reset()
        else:
            _sleep_ms(10)
        self._init_registers()

    # -- register access -------------------------------------------------

    def _write_reg(self, reg, value):
        self._connection.write(bytes([reg | 0x80, value & 0xFF]))

    def _read_reg(self, reg):
        return self._connection.write_read(bytes([reg & 0x7F]), 1)[0]

    def _burst_write(self, reg, data):
        self._connection.write(bytes([reg | 0x80]) + bytes(data))

    def _burst_read(self, reg, n):
        return bytes(self._connection.write_read(bytes([reg & 0x7F]), n))

    # -- initialisation --------------------------------------------------

    def _pulse_reset(self):
        # RESET is active high: drive high for >= 100 us, release, wait 5 ms.
        self._reset_pin.set(True)
        _sleep_ms(1)
        self._reset_pin.set(False)
        _sleep_ms(5)

    def _check_frequency(self, frequency_hz):
        if not (self.FREQ_MIN_HZ <= frequency_hz <= self.FREQ_MAX_HZ):
            raise ValueError(
                "frequency_hz %d out of range [%d, %d]"
                % (frequency_hz, self.FREQ_MIN_HZ, self.FREQ_MAX_HZ)
            )

    def _init_registers(self):
        version = self._read_reg(self._REG_VERSION)
        if version != self._EXPECTED_VERSION:
            raise OSError(
                "SX1272 version mismatch: expected 0x%02X, got 0x%02X"
                % (self._EXPECTED_VERSION, version)
            )
        # LongRangeMode is writable only in SLEEP.
        self._write_reg(self._REG_OP_MODE, 0x00)
        self._write_reg(self._REG_OP_MODE, self._LORA | self._MODE_SLEEP)
        self._write_frequency(self._frequency_hz)
        self._write_reg(self._REG_FIFO_TX_BASE, 0x00)
        self._write_reg(self._REG_FIFO_RX_BASE, 0x00)
        self._write_reg(self._REG_LNA, 0x23)

        self._sf = 7
        self._bw_code = 0
        self._bw_khz = 125
        self._cr_code = 1
        self._crc_on = True
        self._implicit_length = 0
        self._preamble = 8
        self._symb_timeout = 0x64
        self._ldro = 0
        self._write_modem_config()
        self._write_reg(self._REG_SYMB_TIMEOUT, self._symb_timeout & 0xFF)
        self._write_reg(self._REG_PREAMBLE_MSB, 0x00)
        self._write_reg(self._REG_PREAMBLE_LSB, 0x08)
        self._write_reg(self._REG_PAYLOAD_LENGTH, 0x01)
        self._write_reg(self._REG_MAX_PAYLOAD_LEN, 0xFF)
        self._write_reg(self._REG_HOP_PERIOD, 0x00)
        self._write_reg(self._REG_SYNC_WORD, 0x12)
        # AutomaticIFOn (bit 7) must be cleared after every reset.
        detect = self._read_reg(self._REG_DETECT_OPTIMIZE)
        self._write_reg(self._REG_DETECT_OPTIMIZE, (detect & 0x78) | 0x03)
        self._write_reg(self._REG_DETECT_THRESH, 0x0A)
        self._write_reg(self._REG_INVERT_IQ, 0x27)
        self._write_reg(self._REG_INVERT_IQ2, 0x1D)
        if self._pa_boost:
            self._write_tx_power(17, True)
        else:
            self._write_tx_power(14, False)
        self._write_reg(self._REG_IRQ_FLAGS_MASK, 0x00)
        self._write_reg(self._REG_IRQ_FLAGS, 0xFF)
        self._write_reg(self._REG_OP_MODE, self._LORA | self._MODE_STANDBY)

    def _write_modem_config(self):
        self._write_reg(
            self._REG_MODEM_CONFIG_1,
            (self._bw_code << 6) | (self._cr_code << 3)
            | (0x04 if self._implicit_length else 0x00)
            | (0x02 if self._crc_on else 0x00)
            | self._ldro,
        )
        self._write_reg(
            self._REG_MODEM_CONFIG_2,
            (self._sf << 4) | 0x04 | ((self._symb_timeout >> 8) & 0x03),
        )

    # -- frequency, power -----------------------------------------------

    def _write_frequency(self, frequency_hz):
        frf = (frequency_hz * 524288 + self._FXOSC // 2) // self._FXOSC
        self._write_reg(self._REG_FRF_MSB, (frf >> 16) & 0xFF)
        self._write_reg(self._REG_FRF_MID, (frf >> 8) & 0xFF)
        self._write_reg(self._REG_FRF_LSB, frf & 0xFF)

    def _set_frequency(self, frequency_hz):
        self._check_frequency(frequency_hz)
        self._standby()
        self._write_frequency(frequency_hz)
        self._frequency_hz = frequency_hz

    def _write_tx_power(self, power_dbm, pa_boost):
        power = int(round(power_dbm))
        if pa_boost:
            if power >= 20:
                self._write_reg(self._REG_PA_DAC, 0x87)
                self._write_reg(self._REG_OCP, 0x3B)
                self._write_reg(self._REG_PA_CONFIG, 0x80 | 0x0F)
            else:
                power = max(2, min(17, power))
                self._write_reg(self._REG_PA_DAC, 0x84)
                self._write_reg(self._REG_OCP, 0x2B)
                self._write_reg(self._REG_PA_CONFIG, 0x80 | (power - 2))
        else:
            power = max(-1, min(14, power))
            self._write_reg(self._REG_PA_DAC, 0x84)
            self._write_reg(self._REG_OCP, 0x2B)
            self._write_reg(self._REG_PA_CONFIG, power + 1)

    def _set_tx_power(self, power_dbm, pa_boost):
        if pa_boost is None:
            pa_boost = self._pa_boost
        self._write_tx_power(power_dbm, pa_boost)
        self._pa_boost = pa_boost

    # -- modem configuration --------------------------------------------

    def _configure(self, sf, bandwidth_khz, coding_rate, crc, implicit_length):
        if bandwidth_khz == 125:
            bw_code = 0
        elif bandwidth_khz == 250:
            bw_code = 1
        elif bandwidth_khz == 500:
            bw_code = 2
        else:
            raise ValueError("bandwidth_khz must be 125, 250 or 500")
        if sf < 6 or sf > self.MAX_SF:
            raise ValueError("sf %d out of range [6, %d]" % (sf, self.MAX_SF))
        if coding_rate < 5 or coding_rate > 8:
            raise ValueError("coding_rate must be in [5, 8]")
        if implicit_length < 0 or implicit_length > 255:
            raise ValueError("implicit_length must be in [0, 255]")
        if sf == 6 and implicit_length == 0:
            raise ValueError("SF6 requires implicit header (implicit_length > 0)")

        self._standby()
        self._sf = sf
        self._bw_code = bw_code
        self._bw_khz = bandwidth_khz
        self._cr_code = coding_rate - 4
        self._crc_on = bool(crc)
        self._implicit_length = implicit_length
        # LowDataRateOptimize when T_sym = 2**SF / BW >= 16 ms.
        self._ldro = 1 if (1 << sf) >= 16 * bandwidth_khz else 0
        self._write_modem_config()
        detect = self._read_reg(self._REG_DETECT_OPTIMIZE)
        if sf == 6:
            self._write_reg(self._REG_DETECT_OPTIMIZE, (detect & 0x78) | 0x05)
            self._write_reg(self._REG_DETECT_THRESH, 0x0C)
        else:
            self._write_reg(self._REG_DETECT_OPTIMIZE, (detect & 0x78) | 0x03)
            self._write_reg(self._REG_DETECT_THRESH, 0x0A)
        if implicit_length:
            self._write_reg(self._REG_PAYLOAD_LENGTH, implicit_length)

    def _symbol_time_s(self):
        return (1 << self._sf) / (self._bw_khz * 1000.0)

    def _time_on_air(self, length):
        sf = self._sf
        t_sym = self._symbol_time_s()
        ih = 1 if self._implicit_length else 0
        crc = 1 if self._crc_on else 0
        num = 8 * length - 4 * sf + 28 + 16 * crc - 20 * ih
        den = 4 * (sf - 2 * self._ldro)
        blocks = -((-num) // den)  # ceil
        n_pay = 8 + max(blocks * (self._cr_code + 4), 0)
        return (self._preamble + 4.25 + n_pay) * t_sym

    # -- mode helpers ----------------------------------------------------

    def _standby(self):
        self._write_reg(self._REG_OP_MODE, self._LORA | self._MODE_STANDBY)

    def _sleep(self):
        self._write_reg(self._REG_OP_MODE, self._LORA | self._MODE_SLEEP)

    def _start_operation(self, dio0):
        self._standby()
        self._write_reg(self._REG_IRQ_FLAGS, 0xFF)
        self._write_reg(self._REG_DIO_MAPPING_1, dio0)
        self._rx_pending = False
        self._continuous = False

    # -- send ------------------------------------------------------------

    def send(self, data):
        """Transmit one packet and wait for it to leave the antenna.

        Args:
            data: Payload bytes, 1-255 long; in implicit header mode exactly
                `implicit_length` bytes.

        Raises:
            ValueError: If the length is not 1-255, or differs from
                `implicit_length` in implicit header mode.
            OSError: If TxDone does not arrive within 2 x time on air + 100 ms.
        """
        n = len(data)
        if n < 1 or n > 255:
            raise ValueError("payload length %d not in 1..255" % n)
        if self._implicit_length and n != self._implicit_length:
            raise ValueError("implicit header mode needs exactly %d bytes" % self._implicit_length)

        self._start_operation(self._DIO0_TX_DONE)
        self._write_reg(self._REG_FIFO_ADDR_PTR, 0x00)
        self._burst_write(self._REG_FIFO, data)
        self._write_reg(self._REG_PAYLOAD_LENGTH, n)
        self._write_reg(self._REG_OP_MODE, self._LORA | self._MODE_TX)

        limit = int(2000.0 * self._time_on_air(n)) + 100
        start = _now_ms()
        while True:
            if self._read_reg(self._REG_IRQ_FLAGS) & SOURCE_TX_DONE:
                break
            if _elapsed_ms(start) > limit:
                self._standby()
                raise OSError("SX1272 TX timeout")
            _sleep_ms(1)
        self._write_reg(self._REG_IRQ_FLAGS, SOURCE_TX_DONE)
        self._standby()

    # -- receive ---------------------------------------------------------

    def receive(self, timeout_ms=2000):
        """Receive a single packet.

        Args:
            timeout_ms: Receive timeout in milliseconds.

        Returns:
            bytes | None: Payload, or None on timeout or payload CRC error.
        """
        return self._receive(timeout_ms, None)

    def _receive(self, timeout_ms, pin):
        self._start_operation(self._DIO0_RX_DONE)
        t_sym = self._symbol_time_s()
        symbols = int(-(-(timeout_ms / 1000.0) // t_sym))
        symbols = max(4, min(1023, symbols))
        self._symb_timeout = symbols
        self._write_reg(
            self._REG_MODEM_CONFIG_2,
            (self._sf << 4) | 0x04 | ((symbols >> 8) & 0x03),
        )
        self._write_reg(self._REG_SYMB_TIMEOUT, symbols & 0xFF)
        self._write_reg(self._REG_FIFO_ADDR_PTR, 0x00)
        if self._implicit_length:
            self._write_reg(self._REG_PAYLOAD_LENGTH, self._implicit_length)
        self._write_reg(self._REG_OP_MODE, self._LORA | self._MODE_RX_SINGLE)

        guard = timeout_ms + int(1000.0 * self._time_on_air(255)) + 1
        start = _now_ms()
        while True:
            flags = self._read_reg(self._REG_IRQ_FLAGS)
            if pin is not None and not pin.is_high():
                # Only RxDone is mapped to DIO0; a timeout shows in the register.
                flags &= SOURCE_RX_TIMEOUT
            if flags & SOURCE_RX_DONE:
                self._write_reg(self._REG_IRQ_FLAGS, 0xFF)
                if flags & SOURCE_PAYLOAD_CRC_ERROR:
                    return None
                return self._read_payload()
            if flags & SOURCE_RX_TIMEOUT:
                self._write_reg(self._REG_IRQ_FLAGS, SOURCE_RX_TIMEOUT)
                if _elapsed_ms(start) >= timeout_ms:
                    return None
                # Timeout longer than 1023 symbols: arm RXSINGLE again.
                self._write_reg(self._REG_FIFO_ADDR_PTR, 0x00)
                self._write_reg(self._REG_OP_MODE, self._LORA | self._MODE_RX_SINGLE)
            if _elapsed_ms(start) > guard:
                self._standby()
                return None
            _sleep_ms(1)

    def _read_payload(self):
        current = self._read_reg(self._REG_FIFO_RX_CURRENT)
        self._write_reg(self._REG_FIFO_ADDR_PTR, current)
        length = self._read_reg(self._REG_RX_NB_BYTES)
        if length == 0:
            return b""
        return self._burst_read(self._REG_FIFO, length)

    def _receive_continuous(self):
        self._start_operation(self._DIO0_RX_DONE)
        self._write_reg(self._REG_FIFO_ADDR_PTR, 0x00)
        if self._implicit_length:
            self._write_reg(self._REG_PAYLOAD_LENGTH, self._implicit_length)
        self._write_reg(self._REG_OP_MODE, self._LORA | self._MODE_RX_CONT)
        self._continuous = True

    def _read_packet(self):
        flags = self._read_reg(self._REG_IRQ_FLAGS)
        if not (flags & SOURCE_RX_DONE) and not self._rx_pending:
            return None
        self._rx_pending = False
        if flags & SOURCE_PAYLOAD_CRC_ERROR:
            self._write_reg(self._REG_IRQ_FLAGS, flags)
            return None
        if flags:
            self._write_reg(self._REG_IRQ_FLAGS, flags)
        return self._read_payload()

    def _stop_receive(self):
        self._standby()
        self._continuous = False

    # -- CAD -------------------------------------------------------------

    def _channel_active(self):
        self._start_operation(self._DIO0_CAD_DONE)
        self._write_reg(self._REG_OP_MODE, self._LORA | self._MODE_CAD)
        limit = 100 + int(8000.0 * self._symbol_time_s())
        start = _now_ms()
        while True:
            flags = self._read_reg(self._REG_IRQ_FLAGS)
            if flags & SOURCE_CAD_DONE:
                break
            if _elapsed_ms(start) > limit:
                self._standby()
                raise OSError("SX1272 CAD timeout")
            _sleep_ms(1)
        self._write_reg(self._REG_IRQ_FLAGS, SOURCE_CAD_DONE | SOURCE_CAD_DETECTED)
        self._standby()
        return bool(flags & SOURCE_CAD_DETECTED)

    # -- measurements ----------------------------------------------------

    def _rssi(self):
        return -139.0 + self._read_reg(self._REG_RSSI)

    def _last_packet_snr(self):
        raw = self._read_reg(self._REG_PKT_SNR)
        if raw & 0x80:
            raw -= 0x100
        return raw / 4.0

    def _last_packet_rssi(self):
        raw = self._read_reg(self._REG_PKT_RSSI)
        snr = self._last_packet_snr()
        if snr < 0:
            return -139.0 + raw + snr
        return -139.0 + raw


class _SX1272FullMixin:
    """Mixin that re-exposes the Full-only functionality of `_SX1272Base`.

    Combined with a Minimal subclass via
    `class SX1272Full(_SX1272FullMixin, SX1272Minimal)`. Adds the optional
    RESET pin to the constructor and the interrupt API.

    Args:
        connection: Configured SPI connection pointing at the device; its
            `int_pin` (an InputPin wired to DIO0, active high) is optional.
        frequency_hz: Carrier frequency in Hz (860 MHz to 1020 MHz).
        pa_boost: True for the PA_BOOST pin (default), False for RFO.
        reset_pin: Optional OutputPin wired to RESET (active high). The driver
            drives it low after the reset pulse; a board that can float the
            pin may do so instead. RESET must float during power-on reset.
    """

    def __init__(self, connection, frequency_hz, pa_boost=True, reset_pin=None):
        self._reset_pin = reset_pin
        self._callback = None
        self._int_pin_used = None
        self._poll_stop = True
        super().__init__(connection, frequency_hz, pa_boost)

    def reset(self):
        """Pulse RESET and re-run the init sequence (restores all defaults).

        Raises:
            OSError: If no `reset_pin` was passed to the constructor.
        """
        if self._reset_pin is None:
            raise OSError("reset() requires a reset_pin")
        self._pulse_reset()
        self._init_registers()

    def configure(self, sf, bandwidth_khz, coding_rate, crc=True, implicit_length=0):
        """Configure the LoRa modulation parameters.

        Args:
            sf: Spreading factor 6-12 (SX1273: 6-9).
            bandwidth_khz: Signal bandwidth in kHz: 125, 250 or 500.
            coding_rate: Coding rate denominator 5-8 (4/5 ... 4/8).
            crc: True to append and check a payload CRC.
            implicit_length: Greater than 0 selects implicit header mode with
                this fixed payload length (1-255); required for SF6.

        Raises:
            ValueError: If an argument is out of range, or SF6 is requested
                without `implicit_length`.
        """
        self._configure(sf, bandwidth_khz, coding_rate, crc, implicit_length)

    def set_frequency(self, frequency_hz):
        """Set the carrier frequency (returns the chip to STDBY first).

        Args:
            frequency_hz: Carrier frequency in Hz (860 MHz to 1020 MHz).

        Raises:
            ValueError: If `frequency_hz` is out of range.
        """
        self._set_frequency(frequency_hz)

    def set_tx_power(self, power_dbm, pa_boost=None):
        """Set the TX output power.

        Args:
            power_dbm: Output power in dBm. RFO: -1 to +14. PA_BOOST: +2 to +17,
                or +20 (high-power mode, duty cycle at most 1 %); 18 and 19
                are clamped to +17.
            pa_boost: True for PA_BOOST, False for RFO, None keeps the
                current pin.
        """
        self._set_tx_power(power_dbm, pa_boost)

    def set_preamble_length(self, symbols):
        """Set the preamble length.

        Args:
            symbols: Preamble length in symbols, 6-65535.

        Raises:
            ValueError: If `symbols` is out of range.
        """
        if symbols < 6 or symbols > 65535:
            raise ValueError("symbols must be in [6, 65535]")
        self._write_reg(self._REG_PREAMBLE_MSB, (symbols >> 8) & 0xFF)
        self._write_reg(self._REG_PREAMBLE_LSB, symbols & 0xFF)
        self._preamble = symbols

    def set_sync_word(self, sync_word):
        """Set the LoRa sync word.

        Args:
            sync_word: 0x12 for private networks (default), 0x34 for LoRaWAN.
        """
        self._write_reg(self._REG_SYNC_WORD, sync_word)

    def set_invert_iq(self, rx=False, tx=False):
        """Invert the I and Q signals on the receive and/or transmit path.

        Args:
            rx: True to invert the RX path.
            tx: True to invert the TX path.
        """
        self._write_reg(
            self._REG_INVERT_IQ,
            0x26 | (0x00 if tx else 0x01) | (0x40 if rx else 0x00),
        )
        self._write_reg(self._REG_INVERT_IQ2, 0x19 if (rx or tx) else 0x1D)

    def receive(self, timeout_ms=2000, use_interrupt=False):
        """Receive a single packet.

        Args:
            timeout_ms: Receive timeout in milliseconds.
            use_interrupt: True to wait on the DIO0 level (`connection.int_pin`)
                instead of polling RegIrqFlags for RxDone.

        Returns:
            bytes | None: Payload, or None on timeout or payload CRC error.

        Raises:
            OSError: If `use_interrupt` is True and the connection has no
                `int_pin`.
        """
        pin = None
        if use_interrupt:
            pin = getattr(self._connection, "int_pin", None)
            if pin is None:
                raise OSError("use_interrupt=True requires connection.int_pin")
        return self._receive(timeout_ms, pin)

    def receive_continuous(self):
        """Enter continuous receive mode; fetch packets with `read_packet()`."""
        self._receive_continuous()

    def read_packet(self):
        """Fetch the next packet received in continuous mode.

        Returns:
            bytes | None: Payload, or None if no packet is waiting or it had a
                payload CRC error.
        """
        return self._read_packet()

    def stop_receive(self):
        """Leave receive mode and return to STDBY."""
        self._stop_receive()

    def channel_active(self):
        """Run channel activity detection.

        Returns:
            bool: True if a LoRa preamble was detected on the channel.

        Raises:
            OSError: If CadDone does not arrive in time.
        """
        return self._channel_active()

    def time_on_air(self, length):
        """Time on air of a packet with the current settings.

        Args:
            length: Payload length in bytes.

        Returns:
            float: Duration in seconds.
        """
        return self._time_on_air(length)

    def rssi(self):
        """Current channel RSSI in dBm (valid in RX modes)."""
        return self._rssi()

    def last_packet_rssi(self):
        """RSSI of the last received packet in dBm."""
        return self._last_packet_rssi()

    def last_packet_snr(self):
        """SNR of the last received packet in dB (0.25 dB resolution)."""
        return self._last_packet_snr()

    def sleep(self):
        """Enter SLEEP mode (lowest power; FIFO contents are lost)."""
        self._sleep()

    def standby(self):
        """Enter STANDBY mode (crystal on, FIFO accessible)."""
        self._standby()

    def version(self):
        """Read `RegVersion`; 0x22 for the SX1272 and SX1273."""
        return self._read_reg(self._REG_VERSION)

    def on_interrupt(self, callback):
        """Subscribe to DIO0 (RxDone, TxDone or CadDone, whichever is running).

        Delivery: rising edge on `connection.int_pin`; without one, a 5 ms
        polling thread (where threads exist).

        Args:
            callback: Callable(status: int) invoked with the `RegIrqFlags`
                value read at the interrupt; test it against SOURCE_*.
        """
        self._callback = callback
        pin = getattr(self._connection, "int_pin", None)
        self._int_pin_used = pin
        if pin is not None:
            from periph.connection.input_pin import InputPin
            pin.on_edge(self._int_handler, InputPin.RISING)
        else:
            import threading
            self._poll_stop = False
            threading.Thread(target=self._poll_loop, daemon=True).start()

    def off_interrupt(self):
        """Unsubscribe and stop delivery."""
        if self._int_pin_used is not None:
            self._int_pin_used.off_edge(self._int_handler)
            self._int_pin_used = None
        self._poll_stop = True
        self._callback = None

    def _int_handler(self):
        status = self.poll_interrupt()
        callback = self._callback
        if status and callback:
            callback(status)

    def _poll_loop(self):
        while not self._poll_stop:
            self._int_handler()
            _sleep_ms(5)

    def poll_interrupt(self):
        """Read and clear `RegIrqFlags`.

        An RxDone without a payload CRC error is remembered, so a following
        `read_packet()` still returns the packet.

        Returns:
            int: The flags before clearing; test with the SOURCE_* constants.
        """
        flags = self._read_reg(self._REG_IRQ_FLAGS)
        if flags:
            self._write_reg(self._REG_IRQ_FLAGS, flags)
            if flags & SOURCE_RX_DONE:
                self._rx_pending = not (flags & SOURCE_PAYLOAD_CRC_ERROR)
        return flags


class SX1272Minimal(_SX1272Base):
    """SX1272 minimal driver: send and receive LoRa packets (SF 6-12).

    Args:
        connection: Configured SPI connection pointing at the device.
        frequency_hz: Carrier frequency in Hz (860 MHz to 1020 MHz).
        pa_boost: True if the antenna is wired to PA_BOOST (default), False
            for RFO.
    """

    MAX_SF = 12


class SX1273Minimal(_SX1272Base):
    """SX1273 minimal driver: send and receive LoRa packets (SF 6-9).

    Args:
        connection: Configured SPI connection pointing at the device.
        frequency_hz: Carrier frequency in Hz (860 MHz to 1020 MHz).
        pa_boost: True if the antenna is wired to PA_BOOST (default), False
            for RFO.
    """

    MAX_SF = 9


class SX1272Full(_SX1272FullMixin, SX1272Minimal):
    """SX1272 full driver: complete LoRa configuration, CAD, RSSI/SNR, interrupt."""


class SX1273Full(_SX1272FullMixin, SX1273Minimal):
    """SX1273 full driver: complete LoRa configuration, CAD, RSSI/SNR, interrupt."""
