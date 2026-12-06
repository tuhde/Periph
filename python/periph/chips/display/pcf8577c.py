"""PCF8577C — 32/64-segment LCD direct/duplex driver (NXP).

Drives up to 32 segments in direct drive (one backplane BP1) or 64 segments
in duplex drive (BP1/BP2) through a two-line I²C interface. The chip is
write-only (fixed 7-bit address 0x3A); the driver never reads. The same
driver file is used on MicroPython, CircuitPython, and Linux hosts.

Protocol: every transaction is ``[control byte] [segment byte]…``. The
control byte is ``MODE BANK V5 V4 V3 V2 V1 V0``: MODE 0 = direct / 1 = duplex,
BANK selects the displayed memory (direct drive: 0 = even registers, 1 = odd
registers), V5:V3 the hardware subaddress of the target device in a cascade
and V2:V0 the first segment byte register. The segment byte vector advances
after every byte (by 2 in direct drive, by 1 in duplex). A transaction that
contains only the control byte changes MODE/BANK without touching the data.

Args:
    connection: Plain I²C ``Connection`` bound to 0x3A.
"""

I2C_ADDRESS = 0x3A

#: Number of segments of one device.
SEGMENTS = 32

_MODE = 0x80
_BANK = 0x40
_MASK = 0xFFFFFFFF


def _mask_bytes(bits):
    """Four little-endian bytes of a 32-bit segment mask (bit 0 = S1)."""
    return bytes([bits & 0xFF, (bits >> 8) & 0xFF, (bits >> 16) & 0xFF, (bits >> 24) & 0xFF])


class PCF8577CMinimal:
    """PCF8577C LCD driver — minimal interface (32 segments, direct drive).

    Construction blanks the display in one transaction: control byte 0x00
    (direct drive, bank A, subaddress 0) followed by four zero bytes. The
    host should wait about 1 ms after power-on before constructing it.

    Default configuration (written at construction):
        - direct drive (MODE 0), bank A displayed, hardware subaddress 0
        - all 32 segments off

    Args:
        connection: Plain I²C ``Connection`` bound to 0x3A.
    """

    SEGMENTS = SEGMENTS

    def __init__(self, connection):
        self._connection = connection
        self._mode = 0
        self._bank = 0
        self._sub = 0
        # Shadow of the even (bank A / BP1) and odd (bank B / BP2) registers.
        self._masks = [0, 0]
        self._write_direct(0, 0)

    def _control(self, register):
        """Control byte for the current MODE, BANK and subaddress."""
        return self._mode | (self._bank << 6) | (self._sub << 3) | (register & 0x07)

    def _write_direct(self, bank, bits):
        """Load four segment bytes into the even (0) or odd (1) registers."""
        self._masks[bank] = bits
        self._connection.write(bytes([self._control(bank)]) + _mask_bytes(bits))

    def _current(self):
        """Segment mask that set_segment() modifies."""
        return self._masks[self._bank]

    def clear(self):
        """Switch all segments off (one transaction)."""
        self.write_segments(0)

    def set_segment(self, segment, on=True):
        """Switch one segment on or off; the others keep their state.

        Updates the shadow copy and writes all four segment bytes.

        Args:
            segment: Segment number, 1–32 (S1–S32).
            on: True to switch the segment on, False to switch it off.

        Raises:
            ValueError: If segment is outside 1–32.
        """
        if not 1 <= segment <= SEGMENTS:
            raise ValueError('segment must be 1..32')
        bit = 1 << (segment - 1)
        bits = self._current()
        self.write_segments(bits | bit if on else bits & ~bit)

    def write_segments(self, bits):
        """Write all 32 segments in one transaction.

        Args:
            bits: 32-bit mask; bit 0 = S1 … bit 31 = S32, 1 = on.
        """
        self._write_direct(self._bank, bits & _MASK)

    def write_raw(self, data):
        """Write raw segment bytes into bank A, starting at register 0.

        Direct drive stores S1–S8, S9–S16, S17–S24 and S25–S32 in the
        successive bytes (bit 0 = lowest segment of the byte).

        Args:
            data: One to four bytes.

        Raises:
            ValueError: If data is empty or longer than four bytes.
        """
        data = bytes(data)
        if not 1 <= len(data) <= 4:
            raise ValueError('data must be 1..4 bytes')
        for i, value in enumerate(data):
            self._masks[0] = (self._masks[0] & ~(0xFF << (8 * i))) | (value << (8 * i))
        self._connection.write(bytes([self._control(0)]) + data)


class PCF8577CFull(PCF8577CMinimal):
    """PCF8577C full interface — extends Minimal with duplex drive (64
    segments), the two display memories, cascade subaddressing, raw writes
    with an explicit segment byte vector and the output-expander use.

    The driver keeps a shadow of both memories (direct drive: bank A / B,
    duplex: BP1 / BP2 — the register layout is identical), so single-segment
    updates never read the chip. Switching MODE does not rewrite the data.

    Args:
        connection: Plain I²C ``Connection`` bound to 0x3A.
    """

    def __init__(self, connection):
        super().__init__(connection)

    def _current(self):
        return self._masks[0] if self._mode else self._masks[self._bank]

    def write_segments(self, bits):
        """Write all 32 segments in one transaction.

        In duplex mode this loads backplane 1 and keeps backplane 2.

        Args:
            bits: 32-bit mask; bit 0 = S1 … bit 31 = S32, 1 = on.
        """
        bits &= _MASK
        if self._mode:
            self.write_duplex(bits, self._masks[1])
        else:
            self._write_direct(self._bank, bits)

    def set_mode(self, duplex):
        """Select direct (32 segments) or duplex (64 segments) drive.

        Sends the control byte alone; the segment registers are unchanged.

        Args:
            duplex: True for duplex drive (BP1 + BP2), False for direct drive.
        """
        self._mode = _MODE if duplex else 0
        self._connection.write(bytes([self._control(0)]))

    def write_duplex(self, bp1, bp2):
        """Write both backplane masks of a duplex display.

        In duplex mode this is one eight-byte transaction
        ``[bp1_0, bp2_0, bp1_1, bp2_1, …]``; in direct drive the same data
        is stored in bank A (bp1) and bank B (bp2) by two transactions.

        Args:
            bp1: 32-bit mask for backplane 1 (bit 0 = S1).
            bp2: 32-bit mask for backplane 2 (bit 0 = S1).
        """
        bp1 &= _MASK
        bp2 &= _MASK
        if not self._mode:
            self._write_direct(0, bp1)
            self._write_direct(1, bp2)
            return
        self._masks = [bp1, bp2]
        data = bytearray()
        for i in range(4):
            data.append((bp1 >> (8 * i)) & 0xFF)
            data.append((bp2 >> (8 * i)) & 0xFF)
        self._connection.write(bytes([self._control(0)]) + bytes(data))

    def set_segment_duplex(self, segment, backplane, on=True):
        """Switch one segment of one backplane on or off.

        Args:
            segment: Segment number, 1–32.
            backplane: 1 or 2.
            on: True to switch the segment on, False to switch it off.

        Raises:
            ValueError: If segment is outside 1–32 or backplane is not 1 or 2.
        """
        if not 1 <= segment <= SEGMENTS:
            raise ValueError('segment must be 1..32')
        if backplane not in (1, 2):
            raise ValueError('backplane must be 1 or 2')
        bit = 1 << (segment - 1)
        masks = list(self._masks)
        masks[backplane - 1] = masks[backplane - 1] | bit if on else masks[backplane - 1] & ~bit
        self.write_duplex(masks[0], masks[1])

    def write_bank(self, bank, bits):
        """Load one display memory without changing which one is displayed.

        Direct drive: bank 0 (even registers) or 1 (odd registers). In
        duplex mode bank 0 is backplane 1 and bank 1 is backplane 2.

        Args:
            bank: 0 (bank A) or 1 (bank B).
            bits: 32-bit mask; bit 0 = S1.

        Raises:
            ValueError: If bank is not 0 or 1.
        """
        if bank not in (0, 1):
            raise ValueError('bank must be 0 or 1')
        bits &= _MASK
        if self._mode:
            masks = list(self._masks)
            masks[bank] = bits
            self.write_duplex(masks[0], masks[1])
        else:
            self._write_direct(bank, bits)

    def show_bank(self, bank):
        """Display bank A or B (direct drive).

        Sends the control byte alone, so the segment data stay untouched.

        Args:
            bank: 0 (bank A, even registers) or 1 (bank B, odd registers).

        Raises:
            ValueError: If bank is not 0 or 1.
        """
        if bank not in (0, 1):
            raise ValueError('bank must be 0 or 1')
        self._bank = bank
        self._connection.write(bytes([self._control(0)]))

    def set_subaddress(self, subaddress):
        """Select the cascaded device for the following writes.

        Sets SBV bits V5:V3 of every following control byte; the chip whose
        A2:A0 pins match loads the data. Makes no bus access. The shadow
        copy is shared by all subaddresses.

        Args:
            subaddress: 0–7.

        Raises:
            ValueError: If subaddress is outside 0–7.
        """
        if not 0 <= subaddress <= 7:
            raise ValueError('subaddress must be 0..7')
        self._sub = subaddress

    def write_raw_at(self, sbv, data):
        """Write raw segment bytes starting at an explicit segment byte vector.

        The control byte carries the current MODE and BANK bits and ``sbv``
        (V5:V0: subaddress << 3 | register). The vector auto-increments per
        byte and rolls over across cascaded devices. The shadow copy is not
        updated.

        Args:
            sbv: Segment byte vector, 0–63.
            data: Segment bytes (an empty value sends the control byte only).

        Raises:
            ValueError: If sbv is outside 0–63.
        """
        if not 0 <= sbv <= 63:
            raise ValueError('sbv must be 0..63')
        self._connection.write(bytes([self._mode | (self._bank << 6) | sbv]) + bytes(data))

    def output_expander(self, bits):
        """Use the segment outputs as an I²C output expander.

        Identical to :meth:`write_segments`; a 1 drives the output active
        in the LCD sense (LCD bias levels apply, not logic levels).

        Args:
            bits: 32-bit mask; bit 0 = S1.
        """
        self.write_segments(bits)
