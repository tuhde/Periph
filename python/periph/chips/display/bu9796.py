"""BU9796 (BU97960MUV) — Low duty LCD segment driver (ROHM).

1/8 duty (SEG0-SEG14 x COM0-COM7, up to 120 segments, 1/4 bias) or 1/4 duty
(up to 76 segments, 1/3 bias) with a 15-byte display RAM (DDRAM), a 32-step
electrical volume register (EVR) for the LCD contrast and a selectable frame
frequency. The I2C address is fixed at 0x3E. The same driver file is used on
MicroPython, CircuitPython and Linux hosts.

Every command byte carries a C bit (bit 7): C = 1 means another command
follows, C = 0 means display data follows. The driver keeps a 15-byte shadow
of the display RAM (one byte per DDRAM address, bit n = COMn in 1/8 duty).

Args:
    connection: Connection (I²C) pointing at the device (0x3E).
"""

import time

I2C_ADDRESS = 0x3E

SEGMENTS = 15
COMMONS = 8

# Command bytes with C = 1 (another command follows).
_ICSET = 0xF0           # | P2 frame inversion 0x04, P1 reset 0x02, P0 display on 0x01
_ICSET_RESET = 0xF2
_ICSET_FRAME_INV = 0x04
_ICSET_DISPLAY_ON = 0x01
_DISCTL = 0xE2          # | (P3 P2) << 2
_EVRSET = 0xC0          # | EVR 0-31
_MODESET = 0xFC         # | FRSEL << 1 | duty 1/4
_APCTL = 0xF8           # | APON << 1 | APOFF
_ADSET_READ = 0x80      # | 0x0F (REG1) or 0x10 (REG2)

# Frame frequency (Hz) -> (DISCTL P3 P2, FRSEL).
_FRAME_RATES = {80: (0, 0), 71: (1, 0), 64: (2, 0), 50: (3, 0),
                233: (0, 1), 197: (1, 1), 160: (2, 1), 122: (3, 1)}

# Multiplier for every wait; tests set it to 0.0 to skip the sleeps.
_WAIT_FACTOR = 1.0


def _sleep_ms(ms):
    if _WAIT_FACTOR > 0 and ms > 0:
        time.sleep(ms * _WAIT_FACTOR / 1000.0)


def _frame_wait_ms(hz):
    # Two nominal frames: covers one frame at the slowest oscillator spread.
    return (2000 + hz - 1) // hz


class BU9796Minimal:
    """BU9796 segment LCD driver — minimal interface.

    The constructor runs the datasheet start sequence: software reset,
    80 Hz frame frequency, EVR 0, 1/8 duty and 1/4 bias, all 15 RAM bytes
    cleared, then display on (frame inversion). Segments are set in a
    15-byte shadow RAM and written to the chip.

    Args:
        connection: Connection (I²C) pointing at the device.
    """

    def __init__(self, connection):
        self._connection = connection
        self._shadow = bytearray(SEGMENTS)
        self._display = True
        self._frame_inversion = True
        self._evr = 0
        self._duty8 = True
        self._hz = 80
        self._connection.write(bytes([_ICSET_RESET, _DISCTL, _EVRSET, _MODESET, 0x00])
                               + bytes(SEGMENTS))
        self._connection.write(bytes([self._icset()]))
        _sleep_ms(_frame_wait_ms(self._hz))

    def _icset(self):
        return (_ICSET | (_ICSET_FRAME_INV if self._frame_inversion else 0)
                | (_ICSET_DISPLAY_ON if self._display else 0))

    def _write_data(self, address, data):
        self._connection.write(bytes([address]) + bytes(data))

    def clear(self):
        """Zero all 15 RAM bytes (all segments off) and the shadow RAM."""
        self._shadow = bytearray(SEGMENTS)
        self._write_data(0, self._shadow)

    def write_raw(self, address, data):
        """Write display data starting at a DDRAM address (ADSET + data).

        In 1/8 duty each byte is one segment column (bit n = COMn). The
        bytes are also copied into the shadow RAM.

        Args:
            address: DDRAM address, 0-14.
            data: bytes to write.

        Raises:
            ValueError: if address is outside 0-14 or address + len(data) > 15.
        """
        data = bytes(data)
        if not 0 <= address < SEGMENTS or address + len(data) > SEGMENTS:
            raise ValueError('address + len(data) must be within 0-15')
        self._shadow[address:address + len(data)] = data
        self._write_data(address, data)

    def set_segment(self, seg, com, on=True):
        """Set or clear one segment in the shadow RAM and write its column.

        Args:
            seg: segment column, 0-14.
            com: common line, 0-7.
            on: True lights the segment, False clears it.

        Raises:
            ValueError: if seg or com is out of range.
        """
        if not 0 <= seg < SEGMENTS:
            raise ValueError('seg must be 0-14')
        if not 0 <= com < COMMONS:
            raise ValueError('com must be 0-7')
        if on:
            self._shadow[seg] |= 1 << com
        else:
            self._shadow[seg] &= ~(1 << com) & 0xFF
        self._write_data(seg, self._shadow[seg:seg + 1])

    def update(self):
        """Write the whole 15-byte shadow RAM in one transaction."""
        self._write_data(0, self._shadow)


class BU9796Full(BU9796Minimal):
    """BU9796 full interface — extends Minimal with display on/off,
    contrast (EVR), duty/bias, frame frequency, inversion mode, all-pixel
    control, software reset, register read-back and shadow-RAM pixel read.

    Args:
        connection: Connection (I²C) pointing at the device.
    """

    def _command(self, *cmds):
        self._connection.write(bytes(cmds))

    def _modeset(self):
        return _MODESET | (_FRAME_RATES[self._hz][1] << 1) | (0 if self._duty8 else 1)

    def display_on(self):
        """Switch the display on (ICSET P0, keeps the waveform bit).

        Waits two frames afterwards so a following display_off is never
        sent within one frame of display on.
        """
        self._display = True
        self._command(self._icset())
        _sleep_ms(_frame_wait_ms(self._hz))

    def display_off(self):
        """Switch the display off (ICSET P0 = 0, keeps the waveform bit)."""
        self._display = False
        self._command(self._icset())

    def set_contrast(self, evr):
        """Set the electrical volume register (EVRSET).

        Args:
            evr: 0-31; 0 drives V0 = VLCD (highest contrast), 31 about 0.49 x VLCD.

        Raises:
            ValueError: if evr is outside 0-31.
        """
        if not 0 <= evr <= 31:
            raise ValueError('evr must be 0-31')
        self._evr = evr
        self._command(_EVRSET | evr)

    def set_duty(self, duty8):
        """Select the duty and bias (MODESET P0).

        Args:
            duty8: True = 1/8 duty and 1/4 bias, False = 1/4 duty and 1/3 bias.
        """
        self._duty8 = bool(duty8)
        self._command(self._modeset())

    def set_frame_rate(self, hz):
        """Set the frame frequency (DISCTL P3 P2 + MODESET FRSEL).

        Args:
            hz: 80, 71, 64 or 50 (normal mode) or 233, 197, 160 or 122
                (200 Hz mode).

        Raises:
            ValueError: on any other value.
        """
        if hz not in _FRAME_RATES:
            raise ValueError('hz must be one of 80, 71, 64, 50, 233, 197, 160, 122')
        self._hz = hz
        self._command(_DISCTL | (_FRAME_RATES[hz][0] << 2), self._modeset())

    def set_inversion(self, line):
        """Select the LCD drive waveform (ICSET P2, keeps the display bit).

        Args:
            line: True = line inversion, False = frame inversion (reset).
        """
        self._frame_inversion = not line
        self._command(self._icset())

    def all_pixels(self, mode):
        """Force all pixels on or off, or return to RAM display (APCTL).

        Args:
            mode: 'normal', 'on' or 'off'.

        Raises:
            ValueError: on any other mode.
        """
        codes = {'normal': 0, 'on': 2, 'off': 1}
        if mode not in codes:
            raise ValueError("mode must be 'normal', 'on' or 'off'")
        self._command(_APCTL | codes[mode])

    def software_reset(self):
        """Software reset (ICSET P1, 0xF2): display off, address 0, EVR 0,
        80 Hz, frame inversion, 1/8 duty. The DDRAM and the shadow RAM
        keep their contents; call update() and display_on() afterwards.
        """
        self._command(_ICSET_RESET)
        self._display = False
        self._frame_inversion = True
        self._evr = 0
        self._duty8 = True
        self._hz = 80

    def read_register(self, which):
        """Read REG1 or REG2 in read mode (ADSET 0x8F / 0x90, then a read).

        Args:
            which: 1 (REG1: FRSEL, duty, reset condition, EVR) or
                2 (REG2: frame frequency, waveform, display, APON, APOFF).

        Returns:
            int: the register byte.

        Raises:
            ValueError: if which is not 1 or 2.
            NotImplementedError: if the connection cannot read.
        """
        if which not in (1, 2):
            raise ValueError('which must be 1 or 2')
        if not hasattr(self._connection, 'read'):
            raise NotImplementedError('connection cannot read')
        self._command(_ADSET_READ | (0x0F if which == 1 else 0x10))
        return self._connection.read(1)[0]

    def get_pixel(self, seg, com):
        """Return one segment from the shadow RAM (no bus access).

        Args:
            seg: segment column, 0-14.
            com: common line, 0-7.

        Returns:
            bool: True if the segment is set.

        Raises:
            ValueError: if seg or com is out of range.
        """
        if not 0 <= seg < SEGMENTS:
            raise ValueError('seg must be 0-14')
        if not 0 <= com < COMMONS:
            raise ValueError('com must be 0-7')
        return bool(self._shadow[seg] & (1 << com))
