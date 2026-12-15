"""Si4702/03 FM stereo radio tuner driver (Silicon Labs, 76-108 MHz).

One driver serves both parts: the Si4703 adds an RDS/RBDS decoder to the
otherwise identical Si4702.

Like the RDA5807M, the chip has no register pointer on I2C: a write always
starts at register 0x02 and a read always starts at register 0x0A (wrapping
from 0x0F to 0x00). The driver keeps a shadow copy of registers 0x02-0x07 and
resends 0x02 upward on every change. Register 0x07 is only written during the
crystal-oscillator start-up and in `standby`; the chip changes it at power-up.

Unlike the RDA5807M the chip must be reset into 2-wire mode on a GPIO before
it answers on the bus. Call `reset_2wire` before creating the I2C connection.
The chip's 3-wire interface (25-bit frames) is not SPI compatible and is not
supported.
"""

import struct
import time

BAND_US_EUROPE = 0
BAND_JAPAN_WIDE = 1
BAND_JAPAN = 2

SPACE_200K = 0
SPACE_100K = 1
SPACE_50K = 2

GPIO_HIGH_Z = 0
GPIO_FUNCTION = 1
GPIO_LOW = 2
GPIO_HIGH = 3

SOURCE_RDS_READY = 0x01
SOURCE_SEEK_TUNE_COMPLETE = 0x02

_BASE_KHZ = (87500, 76000, 76000)
_TOP_KHZ = (108000, 108000, 90000)
_SPACE_KHZ = (200, 100, 50)

_DEVICEID = 0x1242

_DSMUTE = 0x8000
_DMUTE = 0x4000
_MONO = 0x2000
_RDSM = 0x0800
_SKMODE = 0x0400
_SEEKUP = 0x0200
_SEEK = 0x0100
_DISABLE = 0x0040
_ENABLE = 0x0001

_TUNE = 0x8000

_RDSIEN = 0x8000
_STCIEN = 0x4000
_RDS = 0x1000
_DE = 0x0800
_AGCD = 0x0400

_VOLEXT = 0x0100

_XOSCEN = 0x8000
_AHIZEN = 0x4000

_RDSR = 0x8000
_STC = 0x4000
_SFBL = 0x2000
_AFCRL = 0x1000
_RDSS = 0x0800
_ST = 0x0100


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


class Si4703Minimal:
    """Si4702/03 minimal driver: tune, set the volume, mute, seek.

    The chip must have been reset into 2-wire mode (see `reset_2wire`) since
    power-on. Construction runs the initialization sequence, which takes
    about 0.3 s (0.9 s with the crystal oscillator).

    Args:
        connection: Configured I2C connection bound to address 0x10.
        frequency_mhz: Initial frequency in MHz (default 100.0).
        volume: Initial volume, 0 (mute) to 15 (default 8).
        crystal_oscillator: True if a 32.768 kHz crystal sits on RCLK and
            GPIO3 (default False: external clock on RCLK).

    Raises:
        OSError: If DEVICEID is not 0x1242 (chip not found), or a tune times out.
        ValueError: If `frequency_mhz` or `volume` is out of range.
    """

    BAND_US_EUROPE = BAND_US_EUROPE
    BAND_JAPAN_WIDE = BAND_JAPAN_WIDE
    BAND_JAPAN = BAND_JAPAN
    SPACE_200K = SPACE_200K
    SPACE_100K = SPACE_100K
    SPACE_50K = SPACE_50K
    GPIO_HIGH_Z = GPIO_HIGH_Z
    GPIO_FUNCTION = GPIO_FUNCTION
    GPIO_LOW = GPIO_LOW
    GPIO_HIGH = GPIO_HIGH
    SOURCE_RDS_READY = SOURCE_RDS_READY
    SOURCE_SEEK_TUNE_COMPLETE = SOURCE_SEEK_TUNE_COMPLETE

    @staticmethod
    def reset_2wire(rst, sdio=None):
        """Reset the chip into 2-wire (I2C) mode. Call before creating the I2C bus.

        With `sdio` (datasheet method 1) SDIO is held low during the rising
        edge of RST; SEN must be high. Without it (method 2) the board
        straps GPIO1 and GPIO3 high and only RST is pulsed. The caller
        releases SDIO afterwards and creates the I2C connection on it.

        Args:
            rst: OutputPin wired to RST (active low).
            sdio: Optional OutputPin wired to SDIO.
        """
        if sdio is not None:
            sdio.set(False)
        rst.set(False)
        _sleep_ms(1)
        rst.set(True)
        _sleep_ms(1)

    def __init__(self, connection, frequency_mhz=100.0, volume=8, crystal_oscillator=False):
        if not 0 <= volume <= 15:
            raise ValueError("volume must be 0-15")
        self._connection = connection
        self._xosc = bool(crystal_oscillator)
        self._band = BAND_US_EUROPE
        self._space = SPACE_100K
        self._standby = False
        self._ahiz = False
        self._rds_before = False
        self._mute_before = False
        self._freq_mhz = frequency_mhz
        self._callback = None
        self._int_pin_used = None
        self._poll_stop = True
        self._check_frequency(frequency_mhz)

        words = self._read_words(16)
        if words[6] != _DEVICEID:
            raise OSError("Si4703 not found (DEVICEID 0x{:04X})".format(words[6]))
        self._regs = list(words[8:14])
        if self._xosc:
            self._regs[5] = 0x8100
            self._write_regs(5)
            _sleep_ms(500)
        self._regs[0] = _DMUTE | _SKMODE | _ENABLE
        self._write_regs(0)
        _sleep_ms(110)
        chipid = self._read_words(16)[7]
        self._device = (chipid >> 6) & 0x0F
        self._revision = (chipid >> 10) & 0x3F
        self._firmware = chipid & 0x3F

        self._regs[2] = _DE
        self._regs[3] = (0x19 << 8) | (SPACE_100K << 4) | volume
        self._regs[4] = (4 << 4) | 8
        self._write_regs(4)
        self.set_frequency(frequency_mhz)

    # -- bus helpers ---------------------------------------------------------

    def _write_regs(self, last):
        # Registers are shadowed from 0x02; index 0 is 0x02. Write 0x02..last.
        self._connection.write(struct.pack('>{}H'.format(last + 1), *self._regs[:last + 1]))

    def _read_words(self, count):
        data = self._connection.read(count * 2)
        return struct.unpack('>{}H'.format(count), bytes(data))

    def _status(self, count=1):
        return self._read_words(count)

    def _check_active(self):
        if self._standby:
            raise RuntimeError("Si4703 is in standby")

    def _check_frequency(self, frequency_mhz):
        khz = round(frequency_mhz * 1000)
        if khz < _BASE_KHZ[self._band] or khz > _TOP_KHZ[self._band]:
            raise ValueError("frequency outside the band")

    def _chan(self, frequency_mhz):
        khz = round(frequency_mhz * 1000)
        spacing = _SPACE_KHZ[self._space]
        return (khz - _BASE_KHZ[self._band] + spacing // 2) // spacing

    def _wait_stc(self, set_, poll_ms, timeout_ms):
        start = _now_ms()
        while True:
            status = self._status(2)
            if bool(status[0] & _STC) == set_:
                return status
            if _elapsed_ms(start) >= timeout_ms:
                raise OSError("Si4703 timeout waiting for STC")
            _sleep_ms(poll_ms)

    # -- minimal API ---------------------------------------------------------

    def set_frequency(self, frequency_mhz):
        """Tune to the nearest channel, blocking until the tune completes.

        Args:
            frequency_mhz: Target frequency in MHz.

        Raises:
            ValueError: If the frequency is outside the selected band.
            OSError: If the tune times out.
        """
        self._check_active()
        self._check_frequency(frequency_mhz)
        self._regs[1] = _TUNE | self._chan(frequency_mhz)
        self._write_regs(1)
        _sleep_ms(60)
        try:
            self._wait_stc(True, 10, 500)
        finally:
            self._regs[1] &= ~_TUNE
            self._write_regs(1)
        self._wait_stc(False, 10, 100)
        self._freq_mhz = frequency_mhz

    def frequency(self):
        """Read the tuned frequency.

        Returns:
            float: Frequency in MHz, from READCHAN.
        """
        self._check_active()
        readchan = self._status(2)[1] & 0x03FF
        return (_BASE_KHZ[self._band] + readchan * _SPACE_KHZ[self._space]) / 1000.0

    def set_volume(self, level):
        """Set the output volume.

        Args:
            level: 0 (mute) to 15 (maximum).

        Raises:
            ValueError: If `level` is outside 0-15.
        """
        if not 0 <= level <= 15:
            raise ValueError("volume must be 0-15")
        self._regs[3] = (self._regs[3] & ~0x000F) | level
        self._write_regs(3)

    def mute(self, enable):
        """Mute or unmute the audio output.

        Args:
            enable: True to mute (DMUTE = 0), False for normal operation.
        """
        if enable:
            self._regs[0] &= ~_DMUTE
        else:
            self._regs[0] |= _DMUTE
        self._write_regs(0)

    def seek(self, up=True):
        """Seek to the next station, blocking until the seek completes.

        Args:
            up: True to seek upward in frequency, False downward.

        Returns:
            float or None: The new frequency in MHz, or None if the seek
            hit the band limit or found no station (SF/BL set).

        Raises:
            OSError: If the seek times out.
        """
        self._check_active()
        if up:
            self._regs[0] |= _SEEKUP
        else:
            self._regs[0] &= ~_SEEKUP
        self._regs[0] |= _SEEK
        self._write_regs(0)
        channels = (_TOP_KHZ[self._band] - _BASE_KHZ[self._band]) // _SPACE_KHZ[self._space] + 1
        try:
            status = self._wait_stc(True, 200 if self._xosc else 50, 60 * channels + 1000)
        finally:
            self._regs[0] &= ~_SEEK
            self._write_regs(0)
        self._wait_stc(False, 10, 100)
        if status[0] & _SFBL:
            return None
        self._freq_mhz = (_BASE_KHZ[self._band] + (status[1] & 0x03FF) * _SPACE_KHZ[self._space]) / 1000.0
        return self._freq_mhz


class Si4703Full(Si4703Minimal):
    """Si4702/03 full driver: band and seek configuration, RDS, status, interrupt.

    Args:
        connection: Configured I2C connection bound to address 0x10.
        frequency_mhz: Initial frequency in MHz (default 100.0).
        volume: Initial volume, 0 (mute) to 15 (default 8).
        crystal_oscillator: True if a 32.768 kHz crystal sits on RCLK and GPIO3.
    """

    def configure(self, band=BAND_US_EUROPE, space=SPACE_100K, de_emphasis_us=50, seek_wrap=False):
        """Select band, channel spacing, de-emphasis and the seek limit behaviour.

        Re-tunes to the current frequency, limited to the new band.

        Args:
            band: BAND_US_EUROPE, BAND_JAPAN_WIDE or BAND_JAPAN.
            space: SPACE_200K, SPACE_100K or SPACE_50K.
            de_emphasis_us: 50 or 75 microseconds.
            seek_wrap: True to wrap at the band limit, False to stop.

        Raises:
            ValueError: If an argument is out of range.
        """
        if band not in (0, 1, 2) or space not in (0, 1, 2) or de_emphasis_us not in (50, 75):
            raise ValueError("invalid band, space or de-emphasis")
        self._check_active()
        self._band = band
        self._space = space
        if de_emphasis_us == 50:
            self._regs[2] |= _DE
        else:
            self._regs[2] &= ~_DE
        self._regs[3] = (self._regs[3] & ~0x0030) | (space << 4)
        self._regs[3] = (self._regs[3] & ~0x00C0) | (band << 6)
        if seek_wrap:
            self._regs[0] &= ~_SKMODE
        else:
            self._regs[0] |= _SKMODE
        self._write_regs(3)
        freq = min(max(self._freq_mhz, _BASE_KHZ[band] / 1000.0), _TOP_KHZ[band] / 1000.0)
        self.set_frequency(freq)

    def configure_seek(self, threshold=25, snr=4, impulse=8):
        """Set the seek qualifiers.

        Args:
            threshold: RSSI threshold, 0-127.
            snr: SNR threshold, 0 (off) to 7.
            impulse: Impulse-noise threshold, 0 (off) to 15.

        Raises:
            ValueError: If an argument is out of range.
        """
        if not (0 <= threshold <= 127 and 0 <= snr <= 7 and 0 <= impulse <= 15):
            raise ValueError("seek qualifier out of range")
        self._regs[3] = (self._regs[3] & 0x00FF) | (threshold << 8)
        self._regs[4] = (self._regs[4] & ~0x00FF) | (snr << 4) | impulse
        self._write_regs(4)

    def set_mono(self, enable):
        """Force mono output.

        Args:
            enable: True to force mono, False to allow stereo.
        """
        if enable:
            self._regs[0] |= _MONO
        else:
            self._regs[0] &= ~_MONO
        self._write_regs(0)

    def set_softmute(self, enable, rate=0, attenuation=0):
        """Configure soft mute.

        Args:
            enable: True to enable soft mute (DSMUTE = 0).
            rate: Attack/recover rate, 0 (fastest) to 3.
            attenuation: 0 = 16 dB, 1 = 14 dB, 2 = 12 dB, 3 = 10 dB.

        Raises:
            ValueError: If `rate` or `attenuation` is outside 0-3.
        """
        if not (0 <= rate <= 3 and 0 <= attenuation <= 3):
            raise ValueError("rate and attenuation must be 0-3")
        if enable:
            self._regs[0] &= ~_DSMUTE
        else:
            self._regs[0] |= _DSMUTE
        self._regs[4] = (self._regs[4] & 0x0FFF) | (rate << 14) | (attenuation << 12)
        self._write_regs(4)

    def set_extended_volume_range(self, enable):
        """Lower the volume range by 30 dB (VOLEXT).

        Args:
            enable: True for the extended (quieter) range.
        """
        if enable:
            self._regs[4] |= _VOLEXT
        else:
            self._regs[4] &= ~_VOLEXT
        self._write_regs(4)

    def set_stereo_blend(self, range):
        """Set the stereo/mono blend range (BLNDADJ).

        Args:
            range: 0 = 31-49, 1 = 37-55, 2 = 19-37, 3 = 25-43 dBuV.

        Raises:
            ValueError: If `range` is outside 0-3.
        """
        if not 0 <= range <= 3:
            raise ValueError("range must be 0-3")
        self._regs[2] = (self._regs[2] & ~0x00C0) | (range << 6)
        self._write_regs(2)

    def set_agc(self, enable):
        """Enable or disable the automatic gain control.

        Args:
            enable: True to enable AGC (AGCD = 0).
        """
        if enable:
            self._regs[2] &= ~_AGCD
        else:
            self._regs[2] |= _AGCD
        self._write_regs(2)

    def set_gpio(self, pin, mode):
        """Configure a general-purpose output.

        Args:
            pin: 1, 2 or 3.
            mode: GPIO_HIGH_Z, GPIO_FUNCTION (pin 2: interrupt, pin 3:
                stereo indicator), GPIO_LOW or GPIO_HIGH.

        Raises:
            ValueError: If `pin` or `mode` is invalid, GPIO_FUNCTION is used
                on pin 1, or pin 3 is used with the crystal oscillator.
        """
        if pin not in (1, 2, 3) or not 0 <= mode <= 3:
            raise ValueError("invalid GPIO pin or mode")
        if pin == 1 and mode == GPIO_FUNCTION:
            raise ValueError("GPIO1 has no function mode")
        if pin == 3 and self._xosc:
            raise ValueError("GPIO3 is used by the crystal oscillator")
        shift = (0, 2, 4)[pin - 1]
        self._regs[2] = (self._regs[2] & ~(3 << shift)) | (mode << shift)
        self._write_regs(2)

    def signal_strength(self):
        """Read the received signal strength.

        Returns:
            int: RSSI in dBuV, 0-75.
        """
        self._check_active()
        return self._status(1)[0] & 0x00FF

    def is_stereo(self):
        """Check the stereo indicator.

        Returns:
            bool: True if the station is received in stereo.
        """
        self._check_active()
        return bool(self._status(1)[0] & _ST)

    def is_station(self):
        """Check whether the current channel carries a station.

        Returns:
            bool: True if AFCRL is clear and RSSI is at least the seek threshold.
        """
        self._check_active()
        status = self._status(1)[0]
        return not (status & _AFCRL) and (status & 0xFF) >= (self._regs[3] >> 8)

    def has_rds(self):
        """Check for the RDS decoder.

        Returns:
            bool: True on a Si4703, False on a Si4702.
        """
        return self._device == 9

    def enable_rds(self, enable):
        """Enable or disable the RDS decoder (verbose mode).

        Args:
            enable: True to enable.

        Raises:
            NotImplementedError: On a Si4702 (no RDS).
        """
        if not self.has_rds():
            raise NotImplementedError("Si4702 has no RDS")
        if enable:
            self._regs[2] |= _RDS
            self._regs[0] |= _RDSM
        else:
            self._regs[2] &= ~_RDS
            self._regs[0] &= ~_RDSM
        self._write_regs(2)

    def rds_synchronized(self):
        """Check RDS synchronisation (verbose mode).

        Returns:
            bool: True if RDSS is set.
        """
        self._check_active()
        return bool(self._status(1)[0] & _RDSS)

    def rds_ready(self):
        """Check whether a new RDS group is ready.

        Returns:
            bool: True if RDSR is set.
        """
        self._check_active()
        return bool(self._status(1)[0] & _RDSR)

    def read_rds_group(self, max_errors=2):
        """Read the four RDS blocks if a group is ready.

        Args:
            max_errors: Highest tolerated block error level, 0-2.

        Returns:
            tuple or None: Blocks (A, B, C, D), or None if no group is ready or a
            block has a higher error level than `max_errors`.

        Raises:
            ValueError: If `max_errors` is outside 0-2.
        """
        if not 0 <= max_errors <= 2:
            raise ValueError("max_errors must be 0-2")
        self._check_active()
        w = self._status(6)
        if not w[0] & _RDSR:
            return None
        levels = ((w[0] >> 9) & 3, (w[1] >> 14) & 3, (w[1] >> 12) & 3, (w[1] >> 10) & 3)
        for level in levels:
            if level > max_errors:
                return None
        return (w[2], w[3], w[4], w[5])

    def _set_ahiz(self, enable):
        # Read 0x07 (28 bytes from 0x0A), alter only AHIZEN, write 0x02..0x07 back.
        reg7 = self._read_words(14)[13]
        reg7 = (reg7 | _AHIZEN) if enable else (reg7 & ~_AHIZEN)
        self._connection.write(struct.pack('>6H', *(self._regs[:5] + [reg7])))
        self._ahiz = enable

    def standby(self, enable, audio_high_impedance=False):
        """Power the chip down or up.

        Registers are kept while VIO and RST stay high. While in standby the
        tune, seek and status calls raise RuntimeError.

        Args:
            enable: True to power down, False to power up and re-tune.
            audio_high_impedance: With `enable`, hold the audio outputs at
                VIO/2 while powered down.
        """
        if enable:
            if self._standby:
                return
            self._rds_before = bool(self._regs[2] & _RDS)
            self._mute_before = bool(self._regs[0] & _DMUTE)
            self._regs[2] &= ~_RDS
            self._write_regs(2)
            if audio_high_impedance:
                self._set_ahiz(True)
            self._regs[0] = (self._regs[0] & ~_DMUTE) | _ENABLE | _DISABLE
            self._write_regs(0)
            _sleep_ms(2)
            self._regs[0] &= ~(_ENABLE | _DISABLE)
            self._standby = True
        else:
            if not self._standby:
                return
            if self._ahiz:
                self._set_ahiz(False)
            if self._mute_before:
                self._regs[0] |= _DMUTE
            self._regs[0] |= _ENABLE
            self._regs[0] &= ~_DISABLE
            self._write_regs(0)
            _sleep_ms(110)
            self._standby = False
            if self._rds_before:
                self._regs[2] |= _RDS
                self._write_regs(2)
            self.set_frequency(self._freq_mhz)

    def part_info(self):
        """Read the part identification.

        Returns:
            tuple: (device, revision, firmware); device is 1 for the Si4702 and
            9 for the Si4703.
        """
        return (self._device, self._revision, self._firmware)

    # -- interrupt -----------------------------------------------------------

    def enable_interrupt(self, source):
        """Enable interrupt sources on GPIO2.

        Args:
            source: SOURCE_RDS_READY and/or SOURCE_SEEK_TUNE_COMPLETE.
        """
        if source & SOURCE_RDS_READY:
            self._regs[2] |= _RDSIEN
        if source & SOURCE_SEEK_TUNE_COMPLETE:
            self._regs[2] |= _STCIEN
        self._regs[2] = (self._regs[2] & ~0x000C) | (GPIO_FUNCTION << 2)
        self._write_regs(2)

    def disable_interrupt(self, source):
        """Disable interrupt sources; GPIO2 returns to high impedance when none remain.

        Args:
            source: SOURCE_RDS_READY and/or SOURCE_SEEK_TUNE_COMPLETE.
        """
        if source & SOURCE_RDS_READY:
            self._regs[2] &= ~_RDSIEN
        if source & SOURCE_SEEK_TUNE_COMPLETE:
            self._regs[2] &= ~_STCIEN
        if not self._regs[2] & (_RDSIEN | _STCIEN):
            self._regs[2] &= ~0x000C
        self._write_regs(2)

    def poll_interrupt(self):
        """Read the pending interrupt sources.

        Returns:
            int: Bits SOURCE_RDS_READY and SOURCE_SEEK_TUNE_COMPLETE.
        """
        status = self._status(1)[0]
        return (SOURCE_RDS_READY if status & _RDSR else 0) | \
               (SOURCE_SEEK_TUNE_COMPLETE if status & _STC else 0)

    def on_interrupt(self, callback):
        """Subscribe to GPIO2 pulses.

        Delivery: falling edge on `connection.int_pin`; without one, a 20 ms
        polling thread (where threads exist). Call `enable_interrupt` first.

        Args:
            callback: Callable(status: int) invoked with the source bits.
        """
        self._callback = callback
        pin = getattr(self._connection, "int_pin", None)
        self._int_pin_used = pin
        if pin is not None:
            from periph.connection.input_pin import InputPin
            pin.on_edge(self._int_handler, InputPin.FALLING)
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
        callback = self._callback
        status = self.poll_interrupt()
        if status and callback:
            callback(status)

    def _poll_loop(self):
        while not self._poll_stop:
            self._int_handler()
            _sleep_ms(20)
