"""PCF8566 — 24 × 4 universal LCD segment driver (NXP).

Drives an LCD with up to four backplanes and 24 segments (up to twelve
7-segment digits): static, 1:2, 1:3 or 1:4 multiplex with 1/2 or 1/3 bias,
blinking (including alternate-RAM-bank blinking), RAM bank switching in
static and 1:2 mode and a power-saving mode. The chip is write-only over
I²C (address 0x3E with SA0 = VSS, 0x3F with SA0 = VDD); the driver never
reads. The same driver file is used on MicroPython, CircuitPython, and
Linux hosts.

Protocol: every transaction is ``[command byte]… [display data byte]…``.
Bit 7 of a command byte is the continuation bit C: 1 means another command
follows, 0 marks the last command; all bytes after it are display data.

Args:
    connection: Plain I²C ``Connection`` bound to 0x3E or 0x3F.
"""

I2C_ADDRESS = 0x3E

# Command opcodes (bits 6:0; bit 7 = continuation).
_CMD_MODE_SET = 0x40
_CMD_LOAD_PTR = 0x00
_CMD_DEVICE_SELECT = 0x60
_CMD_BLINK = 0x70
_CMD_BANK_SELECT = 0x78
_CONTINUE = 0x80

# Mode set bits.
_MODE_LP = 0x10
_MODE_E = 0x08
_MODE_B = 0x04

# M1:M0 per number of backplanes (index 1–4).
_MODE_CODES = (None, 0x01, 0x02, 0x03, 0x00)
# Display RAM columns covered by one data byte per number of backplanes.
_COLUMNS_PER_BYTE = (None, 8, 4, 3, 2)

_COLUMNS = 24

#: 7-segment digit bytes 0–9 for the default 1:4 wiring (bits a c b DP f e g d).
SEVEN_SEG = (0xED, 0x60, 0xA7, 0xE3, 0x6A, 0xCB, 0xCF, 0xE0, 0xEF, 0xEB)
#: Decimal point bit, OR it into a SEVEN_SEG byte.
SEG_DP = 0x10
#: Blank digit.
SEG_BLANK = 0x00


def _clear_bytes(backplanes):
    """Number of zero data bytes that cover all 24 RAM columns."""
    cpb = _COLUMNS_PER_BYTE[backplanes]
    return (_COLUMNS + cpb - 1) // cpb


class PCF8566Minimal:
    """PCF8566 LCD segment driver — minimal interface.

    Construction runs the initialization sequence in one transaction:
    mode set (1:4 multiplex, 1/3 bias, display enabled, normal power) and a
    load-data-pointer 0 followed by 12 zero bytes that clear all 24 columns.
    The host must wait at least 1 ms after power-on before constructing it.

    Default configuration (written at construction):
        - 1:4 multiplex, 1/3 bias, display enabled, normal power mode
        - subaddress 0 (A0/A1/A2 = VSS, chip reset state; not written)
        - display RAM cleared

    Args:
        connection: Plain I²C ``Connection`` bound to 0x3E or 0x3F.
    """

    SEVEN_SEG = SEVEN_SEG
    SEG_DP = SEG_DP
    SEG_BLANK = SEG_BLANK

    def __init__(self, connection):
        self._connection = connection
        self._backplanes = 4
        mode = _CMD_MODE_SET | _MODE_E | _MODE_CODES[4]
        self._connection.write(bytes([_CONTINUE | mode, _CMD_LOAD_PTR]) + bytes(_clear_bytes(4)))

    def clear(self):
        """Zero the display RAM; all segments off.

        Sends load-data-pointer 0 followed by enough zero bytes to cover all
        24 columns in the current drive mode (12 in 1:4 mode).
        """
        self._connection.write(bytes([_CMD_LOAD_PTR]) + bytes(_clear_bytes(self._backplanes)))

    def write_raw(self, address, data):
        """Load the data pointer and write raw display data bytes.

        One byte covers 2 columns in 1:4 mode (8 / 4 / 3 in static / 1:2 /
        1:3 mode). An empty ``data`` sends nothing.

        Args:
            address: RAM column address, 0–23.
            data: Display data bytes.

        Raises:
            ValueError: If address is outside 0–23.
        """
        if not 0 <= address < _COLUMNS:
            raise ValueError('address must be 0..23')
        if not data:
            return
        self._connection.write(bytes([_CMD_LOAD_PTR | address]) + bytes(data))

    def set_digit_7seg(self, position, segments):
        """Write one 7-segment byte at RAM column ``position * 2`` (1:4 mode).

        Args:
            position: Digit position, 0–11.
            segments: Segment byte (bits a c b DP f e g d); see ``SEVEN_SEG``
                and ``SEG_DP``.

        Raises:
            ValueError: If position is outside 0–11.
        """
        if not 0 <= position < _COLUMNS // 2:
            raise ValueError('position must be 0..11')
        self.write_raw(position * 2, bytes([segments & 0xFF]))


class PCF8566Full(PCF8566Minimal):
    """PCF8566 full interface — extends Minimal with display enable, drive
    mode and bias, power-saving mode, blinking, RAM bank selection and
    device select for cascaded drivers.

    Every mode-set command is rebuilt from the driver's copy of E, LP,
    bias and drive mode, so changing one field keeps the others.

    Args:
        connection: Plain I²C ``Connection`` bound to 0x3E or 0x3F.
    """

    BLINK_OFF = 0
    BLINK_2_HZ = 1
    BLINK_1_HZ = 2
    BLINK_0_5_HZ = 3

    BIAS_1_3 = 0
    BIAS_1_2 = 1

    def __init__(self, connection):
        super().__init__(connection)
        self._enabled = True
        self._power_saving = False
        self._bias = self.BIAS_1_3

    def _send_mode(self):
        mode = _CMD_MODE_SET | _MODE_CODES[self._backplanes]
        if self._power_saving:
            mode |= _MODE_LP
        if self._enabled:
            mode |= _MODE_E
        if self._bias == self.BIAS_1_2:
            mode |= _MODE_B
        self._connection.write(bytes([mode]))

    def enable(self):
        """Enable the display (mode set with E = 1)."""
        self._enabled = True
        self._send_mode()

    def disable(self):
        """Blank the display (E = 0); the RAM contents are kept."""
        self._enabled = False
        self._send_mode()

    def set_mode(self, backplanes, bias=0):
        """Set the drive mode and bias; display enable and power-saving are kept.

        Args:
            backplanes: 1 (static), 2 (1:2), 3 (1:3) or 4 (1:4 multiplex).
            bias: 0 = 1/3 bias, 1 = 1/2 bias.

        Raises:
            ValueError: If backplanes or bias is out of range.
        """
        if backplanes not in (1, 2, 3, 4):
            raise ValueError('backplanes must be 1..4')
        if bias not in (0, 1):
            raise ValueError('bias must be 0 or 1')
        self._backplanes = backplanes
        self._bias = bias
        self._send_mode()

    def set_power_saving(self, on):
        """Switch power-saving mode (LP bit) on or off.

        Args:
            on: True for power-saving mode, False for normal mode.
        """
        self._power_saving = bool(on)
        self._send_mode()

    def set_blink(self, frequency, alternate_bank=False):
        """Set blinking.

        Args:
            frequency: 0 = off, 1 ≈ 2 Hz, 2 ≈ 1 Hz, 3 ≈ 0.5 Hz (at 200 kHz).
            alternate_bank: True for alternate-RAM-bank blinking (static
                and 1:2 mode only).

        Raises:
            ValueError: If frequency is outside 0–3.
        """
        if frequency not in (0, 1, 2, 3):
            raise ValueError('frequency must be 0..3')
        self._connection.write(bytes([_CMD_BLINK | (0x04 if alternate_bank else 0) | frequency]))

    def set_bank(self, input_bank, output_bank):
        """Select the RAM bank written to and the bank displayed (static and 1:2 only).

        Args:
            input_bank: 0 or 1 — bank that stores arriving display data.
            output_bank: 0 or 1 — bank that is displayed.

        Raises:
            ValueError: If a bank is not 0 or 1.
        """
        if input_bank not in (0, 1) or output_bank not in (0, 1):
            raise ValueError('bank must be 0 or 1')
        self._connection.write(bytes([_CMD_BANK_SELECT | (input_bank << 1) | output_bank]))

    def device_select(self, subaddress):
        """Set the subaddress counter (cascaded drivers).

        Args:
            subaddress: 0–7; must match the A0–A2 pins of the target device.

        Raises:
            ValueError: If subaddress is outside 0–7.
        """
        if not 0 <= subaddress <= 7:
            raise ValueError('subaddress must be 0..7')
        self._connection.write(bytes([_CMD_DEVICE_SELECT | subaddress]))

    def columns_per_byte(self):
        """Return the RAM columns one data byte covers in the current mode.

        Returns:
            int: 8 (static), 4 (1:2), 3 (1:3) or 2 (1:4).
        """
        return _COLUMNS_PER_BYTE[self._backplanes]
