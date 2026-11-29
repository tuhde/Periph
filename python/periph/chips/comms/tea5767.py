import time

# Write block bit masks (W1..W5 = index 0..4 of the shadow).
_MUTE = 0x80     # W1
_SM = 0x40       # W1
_SUD = 0x80      # W3
_SSL_SHIFT = 5   # W3 bits 6:5
_SSL_MASK = 0x60
_HLSI = 0x10     # W3
_MS = 0x08       # W3
_MR = 0x04       # W3
_ML = 0x02       # W3
_SWP1 = 0x01     # W3
_SWP2 = 0x80     # W4
_STBY = 0x40     # W4
_BL = 0x20       # W4
_XTAL = 0x10     # W4
_SMUTE = 0x08    # W4
_HCC = 0x04      # W4
_SNC = 0x02      # W4
_SI = 0x01       # W4
_PLLREF = 0x80   # W5
_DTC = 0x40      # W5

# Read block bit masks.
_RF = 0x80       # R1
_BLF = 0x40      # R1
_STEREO = 0x80   # R3

_F_IF_HZ = 225000
_FREQ_MIN_MHZ = 76.0
_FREQ_MAX_MHZ = 108.0

# Datasheet Fig 3: PLL and level ADC are valid 10 ms after a write.
_SETTLE_MS = 10
# RF poll after a preset tune: 18 x 5 ms (+ the 10 ms settle = 100 ms).
_TUNE_POLL_MS = 5
_TUNE_POLLS = 18
# Search: poll every 10 ms, give up after 10 s.
_SEEK_POLL_MS = 10
_SEEK_POLLS = 1000


def _sleep_ms(ms):
    if hasattr(time, 'sleep_ms'):
        time.sleep_ms(ms)
    else:
        time.sleep(ms / 1000)


def _fref_hz(clock):
    return 32768 if clock == 0 else 50000


def _freq_to_pll(frequency_mhz, high_side, clock):
    # Quantize the input to 1 kHz first so float noise cannot move a rounding edge.
    f_hz = int(frequency_mhz * 1000 + 0.5) * 1000
    f_lo = f_hz + _F_IF_HZ if high_side else f_hz - _F_IF_HZ
    # Round half up in integer arithmetic: floor((4*f_lo + fref/2) / fref).
    fref = _fref_hz(clock)
    n = (4 * f_lo * 2 + fref) // (2 * fref)
    return max(0, min(0x3FFF, n))


def _pll_to_freq(pll, high_side, clock):
    fref = _fref_hz(clock)
    lo_x4 = pll * fref  # 4 x LO frequency in Hz
    f_x4 = lo_x4 - 4 * _F_IF_HZ if high_side else lo_x4 + 4 * _F_IF_HZ
    # Round to the nearest 50 kHz: steps = floor(f / 50000 + 0.5).
    steps = (f_x4 + 100000) // 200000
    return steps / 20.0


class TEA5767Minimal:
    """TEA5767 single-chip FM stereo radio — minimal interface.

    Tunes to a station, mutes, and seeks the next station. No configuration
    required beyond the connection.

    The TEA5767 has no registers: every write sends five control bytes in
    fixed order and every read returns five status bytes. This driver keeps
    a 5-byte shadow of the control bytes and always writes all of them.
    Defaults match the common modules: 32.768 kHz crystal, high-side
    injection, US/Europe search band, 50 µs de-emphasis, soft mute, high cut
    control and stereo noise cancelling on.

    Args:
        connection: I²C connection bound to address 0x60 (plain ``read``/``write``).
        frequency_mhz: Initial frequency in MHz, 76.0-108.0 (default 100.0).
    """

    def __init__(self, connection, frequency_mhz=100.0):
        self._check_frequency(frequency_mhz)
        self._connection = connection
        self._band = 0
        self._clock = 0
        self._high_side = True
        self._muted = False
        self._freq = frequency_mhz
        pll = _freq_to_pll(frequency_mhz, True, 0)
        self._w = bytearray([
            (pll >> 8) & 0x3F,
            pll & 0xFF,
            (2 << _SSL_SHIFT) | _HLSI,
            _XTAL | _SMUTE | _HCC | _SNC,
            0x00,
        ])
        self._write()
        self._wait_tuned()

    @staticmethod
    def _check_frequency(frequency_mhz):
        if not (_FREQ_MIN_MHZ <= frequency_mhz <= _FREQ_MAX_MHZ):
            raise ValueError('frequency_mhz must be 76.0-108.0')

    def _write(self):
        self._connection.write(bytes(self._w))
        _sleep_ms(_SETTLE_MS)

    def _read(self):
        return self._connection.read(5)

    def _set_pll(self, pll):
        self._w[0] = (self._w[0] & 0xC0) | ((pll >> 8) & 0x3F)
        self._w[1] = pll & 0xFF

    def _set_bit(self, index, mask, enable):
        if enable:
            self._w[index] |= mask
        else:
            self._w[index] &= ~mask & 0xFF

    def _wait_tuned(self):
        if self._w[3] & _STBY:
            return
        for _ in range(_TUNE_POLLS):
            if self._read()[0] & _RF:
                return
            _sleep_ms(_TUNE_POLL_MS)

    def _tune(self, frequency_mhz):
        self._set_pll(_freq_to_pll(frequency_mhz, self._high_side, self._clock))
        self._freq = frequency_mhz
        self._write()
        self._wait_tuned()

    def set_frequency(self, frequency_mhz):
        """Preset-tune to a frequency, blocking until the tuning has settled.

        Args:
            frequency_mhz: Target frequency in MHz, 76.0-108.0.

        Raises:
            ValueError: If the frequency is outside 76.0-108.0 MHz.
        """
        self._check_frequency(frequency_mhz)
        self._tune(frequency_mhz)

    def frequency(self):
        """Read the currently tuned frequency from the chip.

        Returns:
            float: Frequency in MHz, from the PLL word in R1/R2, rounded to
            the nearest 0.05 MHz.
        """
        r = self._read()
        return _pll_to_freq(((r[0] & 0x3F) << 8) | r[1], self._high_side, self._clock)

    def mute(self, enable):
        """Mute or unmute the audio output.

        Args:
            enable: True to mute both channels, False to unmute.
        """
        self._muted = bool(enable)
        self._set_bit(0, _MUTE, enable)
        self._write()

    def seek(self, up=True):
        """Search for the next station, blocking until the search ends.

        The audio is muted during the search. At the band limit the tuner is
        re-tuned to the frequency it had before the seek.

        Args:
            up: True to search upward in frequency, False downward.

        Returns:
            float or None: Found frequency in MHz, or None if the band limit
            was reached.

        Raises:
            OSError: If the search does not finish within 10 s.
        """
        f0 = self._freq
        start = f0 + 0.1 if up else f0 - 0.1
        self._set_pll(_freq_to_pll(start, self._high_side, self._clock))
        self._w[0] |= _SM | _MUTE
        self._set_bit(2, _SUD, up)
        self._write()
        r = None
        for _ in range(_SEEK_POLLS):
            r = self._read()
            if r[0] & _RF:
                break
            _sleep_ms(_SEEK_POLL_MS)
        else:
            self._w[0] &= ~_SM & 0xFF
            self._set_bit(0, _MUTE, self._muted)
            self._tune(f0)
            raise OSError(110, 'TEA5767 seek timeout')
        pll = ((r[0] & 0x3F) << 8) | r[1]
        self._w[0] &= ~_SM & 0xFF
        self._set_bit(0, _MUTE, self._muted)
        self._set_pll(pll)
        self._write()
        if r[0] & _BLF:
            self._tune(f0)
            return None
        self._wait_tuned()
        self._freq = _pll_to_freq(pll, self._high_side, self._clock)
        return self._freq


class TEA5767Full(TEA5767Minimal):
    """TEA5767 full interface — extends TEA5767Minimal with band, clock,
    injection and audio-processing configuration, standby, the software
    ports, and status readout.

    Args:
        connection: I²C connection bound to address 0x60 (plain ``read``/``write``).
        frequency_mhz: Initial frequency in MHz, 76.0-108.0 (default 100.0).
    """

    BAND_US_EUROPE = 0
    BAND_JAPAN = 1

    CLOCK_32K = 0
    CLOCK_13M = 1
    CLOCK_6M5 = 2

    DE_EMPHASIS_50US = 0
    DE_EMPHASIS_75US = 1

    SSL_LOW = 1
    SSL_MID = 2
    SSL_HIGH = 3

    def configure(self, band=None, clock=None, high_side_injection=None,
                  de_emphasis=None, search_stop_level=None):
        """Change tuner-level settings and re-tune to the current frequency.

        Only parameters that are not None are changed. The PLL word is
        recomputed because clock and injection side change its meaning.

        Args:
            band: BAND_US_EUROPE (87.5-108 MHz) or BAND_JAPAN (76-91 MHz);
                bounds the search only.
            clock: CLOCK_32K, CLOCK_13M or CLOCK_6M5.
            high_side_injection: True for high-side, False for low-side LO
                injection.
            de_emphasis: DE_EMPHASIS_50US or DE_EMPHASIS_75US.
            search_stop_level: SSL_LOW, SSL_MID or SSL_HIGH.

        Raises:
            ValueError: If a constant is out of range.
        """
        if band is not None:
            if band not in (0, 1):
                raise ValueError('band must be BAND_US_EUROPE or BAND_JAPAN')
            self._band = band
            self._set_bit(3, _BL, band == 1)
        if clock is not None:
            if clock not in (0, 1, 2):
                raise ValueError('clock must be CLOCK_32K, CLOCK_13M or CLOCK_6M5')
            self._clock = clock
            self._set_bit(3, _XTAL, clock == 0)
            self._set_bit(4, _PLLREF, clock == 2)
        if high_side_injection is not None:
            self._high_side = bool(high_side_injection)
            self._set_bit(2, _HLSI, self._high_side)
        if de_emphasis is not None:
            self._set_bit(4, _DTC, de_emphasis == 1)
        if search_stop_level is not None:
            if search_stop_level not in (1, 2, 3):
                raise ValueError('search_stop_level must be SSL_LOW, SSL_MID or SSL_HIGH')
            self._w[2] = (self._w[2] & ~_SSL_MASK & 0xFF) | (search_stop_level << _SSL_SHIFT)
        self._tune(self._freq)

    def set_mono(self, enable):
        """Force mono or allow stereo.

        Args:
            enable: True to force mono, False to allow stereo.
        """
        self._set_bit(2, _MS, enable)
        self._write()

    def set_channel_mute(self, left, right):
        """Mute the left and/or right channel; a muted channel forces mono.

        Args:
            left: True to mute the left channel.
            right: True to mute the right channel.
        """
        self._set_bit(2, _ML, left)
        self._set_bit(2, _MR, right)
        self._write()

    def set_soft_mute(self, enable):
        """Enable or disable soft mute (attenuation at low RF level).

        Args:
            enable: True to enable soft mute.
        """
        self._set_bit(3, _SMUTE, enable)
        self._write()

    def set_high_cut_control(self, enable):
        """Enable or disable high cut control (signal-dependent audio bandwidth).

        Args:
            enable: True to enable high cut control.
        """
        self._set_bit(3, _HCC, enable)
        self._write()

    def set_stereo_noise_cancel(self, enable):
        """Enable or disable stereo noise cancelling (signal-dependent blend).

        Args:
            enable: True to enable stereo noise cancelling.
        """
        self._set_bit(3, _SNC, enable)
        self._write()

    def standby(self, enable):
        """Enter or leave standby (low-current mode, bus stays active).

        Leaving standby blocks until the tuning has settled.

        Args:
            enable: True to enter standby, False to wake up.
        """
        self._set_bit(3, _STBY, enable)
        self._write()
        if not enable:
            self._wait_tuned()

    def set_port(self, port, high):
        """Drive one of the open-collector software ports.

        Args:
            port: 1 (SWPORT1) or 2 (SWPORT2).
            high: True releases the pin (HIGH), False pulls it LOW.

        Raises:
            ValueError: If port is not 1 or 2.
        """
        if port == 1:
            self._set_bit(2, _SWP1, high)
        elif port == 2:
            self._set_bit(3, _SWP2, high)
        else:
            raise ValueError('port must be 1 or 2')
        self._write()

    def set_search_indicator(self, enable):
        """Route the ready flag to pin SWPORT1 instead of software port 1.

        Args:
            enable: True to make SWPORT1 the ready-flag output.
        """
        self._set_bit(3, _SI, enable)
        self._write()

    def is_ready(self):
        """Check the ready flag.

        Returns:
            bool: True if the last preset or search has completed.
        """
        return bool(self._read()[0] & _RF)

    def band_limit_reached(self):
        """Check the band limit flag.

        Returns:
            bool: True if a search ran into the band limit.
        """
        return bool(self._read()[0] & _BLF)

    def is_stereo(self):
        """Check the stereo indicator.

        Returns:
            bool: True if the station is received in stereo.
        """
        return bool(self._read()[2] & _STEREO)

    def signal_level(self):
        """Read the level ADC.

        Returns:
            int: Signal level 0-15 (about 3 dB per step, no absolute scale).
        """
        return self._read()[3] >> 4

    def if_counter(self):
        """Read the IF counter.

        Returns:
            int: Raw IF count 0-127; about 0x37 (225 kHz) when on tune.
        """
        return self._read()[2] & 0x7F

    def read_status(self):
        """Read and decode all status fields from one 5-byte read.

        Returns:
            dict: ``frequency_mhz`` (float), ``ready`` (bool),
            ``band_limit`` (bool), ``stereo`` (bool), ``signal_level``
            (int 0-15), ``if_counter`` (int 0-127).
        """
        r = self._read()
        return {
            'frequency_mhz': _pll_to_freq(((r[0] & 0x3F) << 8) | r[1],
                                          self._high_side, self._clock),
            'ready': bool(r[0] & _RF),
            'band_limit': bool(r[0] & _BLF),
            'stereo': bool(r[2] & _STEREO),
            'signal_level': r[3] >> 4,
            'if_counter': r[2] & 0x7F,
        }
