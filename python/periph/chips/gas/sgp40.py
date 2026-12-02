"""SGP40 MOx VOC sensor module (Sensirion) — raw signal and VOC Index.

The SGP40 speaks a command protocol over I²C (fixed address ``0x59``): a
16-bit command is written MSB first, optionally followed by parameter words
each with a CRC-8 (polynomial ``0x31``, init ``0xFF``); the response is read
in a separate transaction after the measurement duration as 16-bit words,
each followed by a CRC-8. Commands themselves carry no CRC. There is no
register file, so the driver uses a plain ``Connection``.

The sensor outputs the raw signal ``SRAW_VOC`` (ticks, proportional to the
logarithm of the sensing-layer resistance). The VOC Index (1–500, 100 =
typical) is computed by the **Gas Index Algorithm**, ported here from
Sensirion's open-source reference implementation
(https://github.com/Sensirion/gas-index-algorithm, version 3.2.0,
``sensirion_gas_index_algorithm.c``). That algorithm is

    Copyright (c) 2022, Sensirion AG. All rights reserved.
    BSD 3-Clause License (redistribution and use in source and binary forms,
    with or without modification, are permitted provided that the copyright
    notice, this list of conditions and the disclaimer of the BSD 3-Clause
    License are retained; the name of Sensirion AG may not be used to endorse
    derived products without permission).

The algorithm assumes one sample per second; the caller owns that cadence
(the driver only blocks for the 30 ms measurement).
"""

import math
import time


def _delay_ms(ms):
    """Sleep for ``ms`` milliseconds."""
    if ms <= 0:
        return
    if hasattr(time, 'sleep_ms'):
        time.sleep_ms(int(ms))
    else:
        time.sleep(ms / 1000.0)


def crc8(data):
    """Sensirion CRC-8 (polynomial 0x31, init 0xFF, no reflection, no final XOR).

    Args:
        data: Bytes to check (normally one 16-bit word).

    Returns:
        int: The CRC (``crc8(b'\\xBE\\xEF') == 0x92``).
    """
    crc = 0xFF
    for b in data:
        crc ^= b
        for _ in range(8):
            crc = ((crc << 1) ^ 0x31) & 0xFF if crc & 0x80 else (crc << 1) & 0xFF
    return crc


class SGP40Error(OSError):
    """SGP40 error: a CRC mismatch, a short read or a missing general-call connection."""


class GasIndexAlgorithm:
    """Sensirion Gas Index Algorithm (VOC variant) with default tuning.

    Port of the reference implementation (BSD 3-Clause, Copyright (c) 2022
    Sensirion AG). Call ``process()`` once per second with the raw signal.
    Index 100 is the typical indoor level; the learning time is 12 h; the
    first 45 samples (initial blackout) return 0.
    """

    _INITIAL_BLACKOUT = 45.0
    _INDEX_GAIN = 230.0
    _SRAW_STD_INITIAL = 50.0
    _SRAW_STD_BONUS = 220.0
    _TAU_INITIAL_MEAN = 20.0
    _INIT_DURATION_MEAN = 3600.0 * 0.75
    _INIT_TRANSITION_MEAN = 0.01
    _TAU_INITIAL_VARIANCE = 2500.0
    _INIT_DURATION_VARIANCE = 3600.0 * 1.45
    _INIT_TRANSITION_VARIANCE = 0.01
    _GATING_THRESHOLD = 340.0
    _GATING_THRESHOLD_INITIAL = 510.0
    _GATING_THRESHOLD_TRANSITION = 0.09
    _GATING_MAX_DURATION_MINUTES = 60.0 * 3.0
    _GATING_MAX_RATIO = 0.3
    _SIGMOID_L = 500.0
    _SIGMOID_K = -0.0065
    _SIGMOID_X0 = 213.0
    _INDEX_OFFSET = 100.0
    _LP_TAU_FAST = 20.0
    _LP_TAU_SLOW = 500.0
    _LP_ALPHA = -0.2
    _SRAW_MINIMUM = 20000
    _TAU_MEAN_HOURS = 12.0
    _TAU_VARIANCE_HOURS = 12.0
    _GAMMA_SCALING = 64.0
    _ADDITIONAL_GAMMA_MEAN_SCALING = 8.0
    _FIX16_MAX = 32767.0

    def __init__(self):
        self.reset()

    def reset(self):
        """Re-initialise all algorithm state (drops the learned baseline)."""
        self._interval = 1.0
        self._uptime = 0.0
        self._sraw = 0.0
        self._gas_index = 0.0
        # mean/variance estimator
        self._initialized = False
        self._mean = 0.0
        self._sraw_offset = 0.0
        self._std = self._SRAW_STD_INITIAL
        h = self._interval / 3600.0
        g = self._GAMMA_SCALING
        self._gamma_mean = (self._ADDITIONAL_GAMMA_MEAN_SCALING * g * h) / (self._TAU_MEAN_HOURS + h)
        self._gamma_variance = (g * h) / (self._TAU_VARIANCE_HOURS + h)
        self._gamma_initial_mean = (self._ADDITIONAL_GAMMA_MEAN_SCALING * g * self._interval) / (
            self._TAU_INITIAL_MEAN + self._interval)
        self._gamma_initial_variance = (g * self._interval) / (self._TAU_INITIAL_VARIANCE + self._interval)
        self._g_mean = 0.0
        self._g_variance = 0.0
        self._uptime_gamma = 0.0
        self._uptime_gating = 0.0
        self._gating_duration_minutes = 0.0
        self._sig_k = 0.0
        self._sig_x0 = 0.0
        # MOX model
        self._mox_std = self._std
        self._mox_mean = self._mean + self._sraw_offset
        # adaptive low-pass
        self._a1 = self._interval / (self._LP_TAU_FAST + self._interval)
        self._a2 = self._interval / (self._LP_TAU_SLOW + self._interval)
        self._lp_initialized = False
        self._x1 = self._x2 = self._x3 = 0.0

    @staticmethod
    def _sigmoid(k, x0, sample):
        x = k * (sample - x0)
        if x < -50.0:
            return 1.0
        if x > 50.0:
            return 0.0
        return 1.0 / (1.0 + math.exp(x))

    def _calculate_gamma(self):
        limit = self._FIX16_MAX - self._interval
        if self._uptime_gamma < limit:
            self._uptime_gamma += self._interval
        if self._uptime_gating < limit:
            self._uptime_gating += self._interval
        sig = self._sigmoid
        sigmoid_gamma_mean = sig(self._INIT_TRANSITION_MEAN, self._INIT_DURATION_MEAN, self._uptime_gamma)
        gamma_mean = self._gamma_mean + (self._gamma_initial_mean - self._gamma_mean) * sigmoid_gamma_mean
        gating_threshold_mean = self._GATING_THRESHOLD + (
            self._GATING_THRESHOLD_INITIAL - self._GATING_THRESHOLD) * sig(
                self._INIT_TRANSITION_MEAN, self._INIT_DURATION_MEAN, self._uptime_gating)
        sigmoid_gating_mean = sig(self._GATING_THRESHOLD_TRANSITION, gating_threshold_mean, self._gas_index)
        self._g_mean = sigmoid_gating_mean * gamma_mean
        sigmoid_gamma_variance = sig(
            self._INIT_TRANSITION_VARIANCE, self._INIT_DURATION_VARIANCE, self._uptime_gamma)
        gamma_variance = self._gamma_variance + (
            self._gamma_initial_variance - self._gamma_variance) * (sigmoid_gamma_variance - sigmoid_gamma_mean)
        gating_threshold_variance = self._GATING_THRESHOLD + (
            self._GATING_THRESHOLD_INITIAL - self._GATING_THRESHOLD) * sig(
                self._INIT_TRANSITION_VARIANCE, self._INIT_DURATION_VARIANCE, self._uptime_gating)
        sigmoid_gating_variance = sig(
            self._GATING_THRESHOLD_TRANSITION, gating_threshold_variance, self._gas_index)
        self._g_variance = sigmoid_gating_variance * gamma_variance
        self._gating_duration_minutes += (self._interval / 60.0) * (
            (1.0 - sigmoid_gating_mean) * (1.0 + self._GATING_MAX_RATIO) - self._GATING_MAX_RATIO)
        if self._gating_duration_minutes < 0.0:
            self._gating_duration_minutes = 0.0
        if self._gating_duration_minutes > self._GATING_MAX_DURATION_MINUTES:
            self._uptime_gating = 0.0

    def _estimator_process(self, sraw):
        if not self._initialized:
            self._initialized = True
            self._sraw_offset = sraw
            self._mean = 0.0
            return
        if self._mean >= 100.0 or self._mean <= -100.0:
            self._sraw_offset += self._mean
            self._mean = 0.0
        sraw = sraw - self._sraw_offset
        self._calculate_gamma()
        g = self._GAMMA_SCALING
        delta = (sraw - self._mean) / g
        c = self._std - delta if delta < 0.0 else self._std + delta
        scaling = 1.0
        if c > 1440.0:
            scaling = (c / 1440.0) * (c / 1440.0)
        self._std = math.sqrt(scaling * (g - self._g_variance)) * math.sqrt(
            self._std * (self._std / (g * scaling)) + (self._g_variance * delta / scaling) * delta)
        self._mean += (self._g_mean * delta) / self._ADDITIONAL_GAMMA_MEAN_SCALING

    def _sigmoid_scaled(self, sample):
        x = self._SIGMOID_K * (sample - self._SIGMOID_X0)
        if x < -50.0:
            return self._SIGMOID_L
        if x > 50.0:
            return 0.0
        if sample >= 0.0:
            # the VOC offset default (100) is not 1, so shift = (L - 5 * offset) / 4 = 0
            shift = (self._SIGMOID_L - 5.0 * self._INDEX_OFFSET) / 4.0
            return (self._SIGMOID_L + shift) / (1.0 + math.exp(x)) - shift
        return self._SIGMOID_L / (1.0 + math.exp(x))

    def _lowpass(self, sample):
        if not self._lp_initialized:
            self._x1 = self._x2 = self._x3 = sample
            self._lp_initialized = True
        self._x1 = (1.0 - self._a1) * self._x1 + self._a1 * sample
        self._x2 = (1.0 - self._a2) * self._x2 + self._a2 * sample
        delta = abs(self._x1 - self._x2)
        f1 = math.exp(self._LP_ALPHA * delta)
        tau = (self._LP_TAU_SLOW - self._LP_TAU_FAST) * f1 + self._LP_TAU_FAST
        a3 = self._interval / (self._interval + tau)
        self._x3 = (1.0 - a3) * self._x3 + a3 * sample
        return self._x3

    def process(self, sraw):
        """Feed one raw sample (one per second) and return the VOC Index.

        Args:
            sraw: ``SRAW_VOC`` ticks (0–65535).

        Returns:
            int: 0 during the initial blackout (first 45 samples), otherwise 1–500.
        """
        if self._uptime <= self._INITIAL_BLACKOUT:
            self._uptime += self._interval
        else:
            if 0 < sraw < 65000:
                if sraw < self._SRAW_MINIMUM + 1:
                    sraw = self._SRAW_MINIMUM + 1
                elif sraw > self._SRAW_MINIMUM + 32767:
                    sraw = self._SRAW_MINIMUM + 32767
                self._sraw = float(sraw - self._SRAW_MINIMUM)
            model = ((self._sraw - self._mox_mean) / (-1.0 * (self._mox_std + self._SRAW_STD_BONUS))) \
                * self._INDEX_GAIN
            self._gas_index = self._sigmoid_scaled(model)
            self._gas_index = self._lowpass(self._gas_index)
            if self._gas_index < 0.5:
                self._gas_index = 0.5
            if self._sraw > 0.0:
                self._estimator_process(self._sraw)
                self._mox_std = self._std
                self._mox_mean = self._mean + self._sraw_offset
        return int(self._gas_index + 0.5)


def _compensation_words(humidity_rh, temperature_c):
    """Convert relative humidity and temperature to the two 16-bit tick words.

    Args:
        humidity_rh: Relative humidity in %RH (clamped to 0–100) or ``None``.
        temperature_c: Temperature in °C (clamped to -45–130) or ``None``.

    Returns:
        tuple: ``(rh_ticks, t_ticks)``; the defaults (50 %RH, 25 °C) when both are ``None``.

    Raises:
        ValueError: If only one of the two values is given.
    """
    if humidity_rh is None and temperature_c is None:
        return (0x8000, 0x6666)
    if humidity_rh is None or temperature_c is None:
        raise ValueError('humidity_rh and temperature_c must be given together')
    rh = min(max(humidity_rh, 0.0), 100.0)
    t = min(max(temperature_c, -45.0), 130.0)
    return (int(rh * 65535.0 / 100.0 + 0.5), int((t + 45.0) * 65535.0 / 175.0 + 0.5))


class SGP40Minimal:
    """SGP40 VOC sensor — minimal interface.

    Construction reads the 48-bit serial number (presence check); no
    measurement is started (the hotplate starts with the first ``read``).
    Call ``read()`` once per second.

    Default configuration:
        - humidity/temperature compensation 50 %RH / 25 °C
        - Gas Index Algorithm with default tuning (index 100 = typical, learning time 12 h)

    Args:
        connection: Plain I²C ``Connection`` bound to address 0x59.
    """

    ADDRESS = 0x59

    CMD_MEASURE_RAW = 0x260F
    CMD_SELF_TEST = 0x280E
    CMD_HEATER_OFF = 0x3615
    CMD_GET_SERIAL_NUMBER = 0x3682
    GENERAL_CALL_RESET = 0x06

    SELF_TEST_PASSED = 0xD4

    _MEASURE_MS = 30
    _SELF_TEST_MS = 320
    _SHORT_MS = 1
    _RESET_MS = 1

    def __init__(self, connection):
        self._connection = connection
        self._algorithm = GasIndexAlgorithm()
        self._humidity = None
        self._temperature = None
        self._read_words(self.CMD_GET_SERIAL_NUMBER, 3, self._SHORT_MS)

    # --- protocol -----------------------------------------------------------------

    def _write_command(self, command, words=()):
        data = bytearray([(command >> 8) & 0xFF, command & 0xFF])
        for w in words:
            pair = bytes([(w >> 8) & 0xFF, w & 0xFF])
            data += pair + bytes([crc8(pair)])
        self._connection.write(bytes(data))

    def _read_response(self, count):
        """Read ``count`` CRC-checked words (no command written)."""
        data = bytes(self._connection.read(3 * count))
        if len(data) != 3 * count:
            raise SGP40Error('SGP40 short read')
        words = []
        for i in range(count):
            chunk = data[3 * i:3 * i + 2]
            if crc8(chunk) != data[3 * i + 2]:
                raise SGP40Error('SGP40 CRC mismatch')
            words.append((chunk[0] << 8) | chunk[1])
        return words

    def _read_words(self, command, count, delay_ms, words=()):
        """Write ``command`` (+ parameter words), wait ``delay_ms`` and read ``count`` words."""
        self._write_command(command, words)
        _delay_ms(delay_ms)
        return self._read_response(count)

    def _measure_raw(self, humidity_rh, temperature_c):
        words = _compensation_words(humidity_rh, temperature_c)
        return self._read_words(self.CMD_MEASURE_RAW, 1, self._MEASURE_MS, words)[0]

    # --- Minimal API --------------------------------------------------------------

    def read(self):
        """Measure the VOC signal and return the raw ticks and the VOC Index.

        Sends ``0x260F`` with the stored compensation (default 50 %RH / 25 °C),
        waits 30 ms, reads and CRC-checks ``SRAW_VOC`` and feeds it to the Gas
        Index Algorithm. Call once per second; the first 46 samples (initial
        blackout) report a VOC Index of 0.

        Returns:
            dict: ``{voc_raw, voc_index}`` — raw ticks (0–65535) and VOC Index
            (0 during the blackout, otherwise 1–500).

        Raises:
            SGP40Error: On a CRC mismatch or a short read (the algorithm is not advanced).
        """
        raw = self._measure_raw(self._humidity, self._temperature)
        return {'voc_raw': raw, 'voc_index': self._algorithm.process(raw)}


class SGP40Full(SGP40Minimal):
    """SGP40 full interface — raw signal, compensation, self-test and heater control.

    Extends SGP40Minimal with raw and index reads that take live
    humidity/temperature, algorithm reset, stored compensation, the
    self-test, heater off, the serial number, the general-call soft reset and
    raw command access.

    Args:
        connection: Plain I²C ``Connection`` bound to address 0x59.
    """

    # --- measurement ----------------------------------------------------------

    def read_raw(self, humidity_rh=None, temperature_c=None):
        """Read one raw VOC signal (``0x260F``, 30 ms).

        With both arguments the humidity compensation is enabled for this
        measurement; with neither the stored compensation (default 50 %RH /
        25 °C) is sent. The Gas Index Algorithm is not advanced.

        Args:
            humidity_rh: Relative humidity in %RH (0–100), or ``None``.
            temperature_c: Temperature in °C (-45–130), or ``None``.

        Returns:
            int: ``SRAW_VOC`` ticks (0–65535).

        Raises:
            ValueError: If only one of the two arguments is given.
            SGP40Error: On a CRC mismatch or a short read.
        """
        if humidity_rh is None and temperature_c is None:
            humidity_rh, temperature_c = self._humidity, self._temperature
        return self._measure_raw(humidity_rh, temperature_c)

    def read_voc_index(self, humidity_rh=None, temperature_c=None):
        """Read one raw sample and return the VOC Index (advances the algorithm once).

        Args:
            humidity_rh: Relative humidity in %RH, or ``None`` for the stored/default value.
            temperature_c: Temperature in °C, or ``None`` for the stored/default value.

        Returns:
            int: VOC Index — 0 during the initial blackout, otherwise 1–500.

        Raises:
            ValueError: If only one of the two arguments is given.
            SGP40Error: On a CRC mismatch or a short read.
        """
        return self._algorithm.process(self.read_raw(humidity_rh, temperature_c))

    def reset_algorithm(self):
        """Re-initialise the Gas Index Algorithm (drops the learned baseline; blackout restarts)."""
        self._algorithm.reset()

    def set_compensation(self, humidity_rh, temperature_c):
        """Store the compensation used by later ``read``/``read_raw``/``read_voc_index`` calls.

        Args:
            humidity_rh: Relative humidity in %RH, or ``None`` for the defaults.
            temperature_c: Temperature in °C, or ``None`` for the defaults.

        Raises:
            ValueError: If only one of the two arguments is ``None``.
        """
        if (humidity_rh is None) != (temperature_c is None):
            raise ValueError('humidity_rh and temperature_c must be given together')
        self._humidity = humidity_rh
        self._temperature = temperature_c

    # --- diagnostics ----------------------------------------------------------

    def self_test(self):
        """Run the hotplate/MOX self-test (``0x280E``, 320 ms).

        Returns:
            bool: True if the result byte is ``0xD4`` (all tests passed).
        """
        return (self._read_words(self.CMD_SELF_TEST, 1, self._SELF_TEST_MS)[0] >> 8) == self.SELF_TEST_PASSED

    def heater_off(self):
        """Turn the hotplate off (``0x3615``); the next measurement restarts it (allow warm-up)."""
        self._write_command(self.CMD_HEATER_OFF)
        _delay_ms(self._SHORT_MS)

    def serial_number(self):
        """Read the 48-bit serial number (``0x3682``).

        Returns:
            int: ``word0 << 32 | word1 << 16 | word2``.
        """
        w = self._read_words(self.CMD_GET_SERIAL_NUMBER, 3, self._SHORT_MS)
        return (w[0] << 32) | (w[1] << 16) | w[2]

    def soft_reset(self, general_call):
        """Send the general-call soft reset and clear the algorithm state.

        Writes ``0x06`` to the general-call address ``0x00`` and waits 1 ms.
        The reset reaches *every* device on the bus that supports the general
        call — use a dedicated bus.

        Args:
            general_call: Plain ``Connection`` bound to I²C address 0x00.

        Raises:
            SGP40Error: If no general-call connection is given.
        """
        if general_call is None:
            raise SGP40Error('SGP40 soft reset needs a connection bound to address 0x00')
        general_call.write(bytes([self.GENERAL_CALL_RESET]))
        _delay_ms(self._RESET_MS)
        self._algorithm.reset()

    # --- raw access -----------------------------------------------------------

    def read_word(self, command):
        """Raw read: write a 16-bit command, wait 30 ms, read one CRC-checked word.

        Args:
            command: 16-bit command code.

        Returns:
            int: The response word.

        Raises:
            ValueError: If command is not 0–0xFFFF.
            SGP40Error: On a CRC mismatch.
        """
        if not 0 <= command <= 0xFFFF:
            raise ValueError('command must be 0..0xFFFF')
        return self._read_words(command, 1, self._MEASURE_MS)[0]

    def write_command(self, command, data=b''):
        """Raw write: a 16-bit command followed by parameter words with CRCs.

        ``data`` holds the parameter words MSB first without CRCs; the driver
        appends a CRC after every word and waits 1 ms.

        Args:
            command: 16-bit command code.
            data: Parameter bytes, an even number.

        Raises:
            ValueError: If command is not 0–0xFFFF or data has an odd length.
        """
        if not 0 <= command <= 0xFFFF:
            raise ValueError('command must be 0..0xFFFF')
        data = bytes(data)
        if len(data) % 2:
            raise ValueError('data must hold whole 16-bit words')
        words = [(data[i] << 8) | data[i + 1] for i in range(0, len(data), 2)]
        self._write_command(command, words)
        _delay_ms(self._SHORT_MS)
