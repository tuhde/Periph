import time


def _sleep_ms(ms):
    try:
        time.sleep_ms(ms)
    except AttributeError:
        time.sleep(ms / 1000.0)


class EERAM47XXXMinimal:
    """47L04/47C04/47L16/47C16 4/16 Kbit I2C EERAM — minimal interface.

    SRAM that is automatically copied to a backup EEPROM on power loss
    (Auto-Store, needs a VCAP capacitor) and copied back at power-up. The
    host reads and writes the SRAM at bus speed — no write cycle, no ACK
    polling, unlimited endurance. This class only uses the SRAM address and
    never touches the control registers; with a VCAP capacitor fitted and
    Auto-Store enabled (the factory default) the data survives power loss.

    Memory layout:
        0x000-0x1FF — 512 bytes (47L04/47C04), or
        0x000-0x7FF — 2,048 bytes (47L16/47C16); 2-byte big-endian address

    Default configuration (nothing is written):
        - The whole array is addressable as raw bytes
        - write_byte() returns as soon as the transfer completes
        - Writes to a block-protected address are NACKed by the chip

    Args:
        connection: RegisterConnection (I²C or SMBus) with reg_bytes=2 at the
            SRAM address (0x50, 0x52, 0x54 or 0x56, set by pins A2:A1).
        size: Array size in bytes, 512 (47X04) or 2048 (47X16). Default 512.
    """

    def __init__(self, connection, size=512):
        if size not in (512, 2048):
            raise ValueError('size must be 512 or 2048')
        self._connection = connection
        self._size = size

    def _check_address(self, address):
        if address < 0 or address >= self._size:
            raise ValueError('address outside array')

    def read_byte(self, address):
        """Read a single byte (random read).

        Args:
            address: Memory address 0 to size-1.

        Returns:
            int: Byte value 0-255.

        Raises:
            ValueError: If the address is outside the array.
        """
        self._check_address(address)
        return self._connection.read_reg(address, 1)[0]

    def write_byte(self, address, value):
        """Write a single byte (byte write); returns when the transfer completes.

        There is no write cycle and no polling. A write to a block-protected
        address is NACKed by the chip and surfaces as the bus layer's error.

        Args:
            address: Memory address 0 to size-1.
            value:   Byte value 0-255.

        Raises:
            ValueError: If the address is outside the array.
        """
        self._check_address(address)
        self._connection.write_reg(address, value & 0xFF)


class EERAM47XXXFull(EERAM47XXXMinimal):
    """47XXX full interface — extends minimal with block access and control registers.

    Adds sequential read/write/fill split into bus-sized chunks, the STATUS
    register (array-modified flag, Auto-Store enable, block protect, event
    flag) and the software Store / Recall commands. Ranges that would run
    past the last address are rejected instead of silently wrapping to 0x000
    as the hardware would do.

    Args:
        connection: RegisterConnection (I²C or SMBus) with reg_bytes=2 at the
            SRAM address (0x50-0x56).
        size: Array size in bytes, 512 or 2048. Default 512.
        control_connection: RegisterConnection with reg_bytes=1 at the control
            register address (0x18, 0x1A, 0x1C or 0x1E; SRAM address - 0x38).
    """

    _REG_STATUS = 0x00
    _REG_COMMAND = 0x55
    _CMD_STORE = 0x33
    _CMD_RECALL = 0xDD
    _AM = 0x80
    _BP_MASK = 0x1C
    _ASE = 0x02
    _EVENT = 0x01
    _TWC_MS = 1

    def __init__(self, connection, size=512, control_connection=None):
        super().__init__(connection, size)
        if control_connection is None:
            raise ValueError('control_connection is required')
        self._control = control_connection
        self._max_chunk = 30

    @property
    def max_chunk(self):
        """int: Maximum data bytes per bus transaction (default 30).

        Arduino Wire limits a transfer to 32 bytes including the 2 address
        bytes, hence the default of 30. Must be at least 1.
        """
        return self._max_chunk

    @max_chunk.setter
    def max_chunk(self, value):
        if value < 1:
            raise ValueError('max_chunk must be >= 1')
        self._max_chunk = value

    def _check_range(self, address, length):
        if length < 0 or address < 0 or address + length > self._size:
            raise ValueError('range outside array')

    def size(self):
        """Return the array size in bytes.

        Returns:
            int: 512 or 2048.
        """
        return self._size

    def read(self, address, length):
        """Sequential read of `length` bytes starting at `address`.

        Split into transactions of at most `max_chunk` bytes.

        Args:
            address: Starting address.
            length:  Number of bytes to read.

        Returns:
            bytes: `length` bytes from the device.

        Raises:
            ValueError: If address…address+length is not inside the array.
        """
        self._check_range(address, length)
        out = bytearray()
        while length > 0:
            n = self._max_chunk if length > self._max_chunk else length
            out += self._connection.read_reg(address, n)
            address += n
            length -= n
        return bytes(out)

    def write(self, address, data):
        """Sequential write of `data` starting at `address`.

        Split into transactions of at most `max_chunk` bytes; each chunk is a
        fresh transaction with its own address bytes. No delay between chunks.

        Args:
            address: Starting address.
            data:    Bytes to write.

        Raises:
            ValueError: If address…address+len(data) is not inside the array.
        """
        data = bytes(data)
        self._check_range(address, len(data))
        offset = 0
        while offset < len(data):
            chunk = data[offset:offset + self._max_chunk]
            self._connection.write_reg(address + offset, chunk)
            offset += len(chunk)

    def fill(self, address, length, value=0):
        """Write `value` over a range, in `max_chunk`-sized transactions.

        Args:
            address: Starting address.
            length:  Number of bytes to fill.
            value:   Byte value 0-255 (default 0).

        Raises:
            ValueError: If address…address+length is not inside the array.
        """
        self._check_range(address, length)
        value &= 0xFF
        while length > 0:
            n = self._max_chunk if length > self._max_chunk else length
            self._connection.write_reg(address, bytes([value]) * n)
            address += n
            length -= n

    def read_status(self):
        """Read the STATUS register.

        Returns:
            int: STATUS byte (bit 7 AM, bits 4:2 BP, bit 1 ASE, bit 0 EVENT).
        """
        return self._control.read_reg(self._REG_STATUS, 1)[0]

    def _write_status(self, value):
        self._control.write_reg(self._REG_STATUS, value & 0xFF)
        _sleep_ms(self._TWC_MS)

    def array_modified(self):
        """Return True if the SRAM was written since the last Store/Recall (AM bit)."""
        return bool(self.read_status() & self._AM)

    def auto_store_enabled(self):
        """Return True if Auto-Store on power-down is enabled (ASE bit)."""
        return bool(self.read_status() & self._ASE)

    def set_auto_store(self, enable):
        """Enable or disable Auto-Store (read-modify-write of STATUS).

        Waits the STATUS write cycle (TWC, 1 ms) afterwards. Disable it when
        no VCAP capacitor is fitted.

        Args:
            enable: True to enable Auto-Store.
        """
        status = self.read_status() & (self._BP_MASK | self._ASE | self._EVENT)
        status = (status | self._ASE) if enable else (status & ~self._ASE)
        self._write_status(status)

    def event(self):
        """Return True if a Hardware Store pulse was detected on HS (EVENT bit)."""
        return bool(self.read_status() & self._EVENT)

    def clear_event(self):
        """Clear the EVENT flag (read-modify-write of STATUS, waits TWC)."""
        status = self.read_status() & (self._BP_MASK | self._ASE)
        self._write_status(status)

    def block_protect(self):
        """Return the block-protect setting BP2:BP0.

        Returns:
            int: 0 (none) to 7 (whole array); 1 = upper 1/64 … 6 = upper 1/2.
        """
        return (self.read_status() & self._BP_MASK) >> 2

    def set_block_protect(self, bp):
        """Write the block-protect bits BP2:BP0 (waits TWC).

        Args:
            bp: 0 (none), 1 (upper 1/64), 2 (1/32), 3 (1/16), 4 (1/8),
                5 (1/4), 6 (1/2), 7 (all).

        Raises:
            ValueError: If bp is outside 0-7.
        """
        if bp < 0 or bp > 7:
            raise ValueError('bp must be 0-7')
        status = self.read_status() & (self._ASE | self._EVENT)
        self._write_status(status | (bp << 2))

    def store(self):
        """Software Store: copy SRAM to EEPROM, then wait TSTORE (8 ms / 25 ms)."""
        self._control.write_reg(self._REG_COMMAND, self._CMD_STORE)
        _sleep_ms(8 if self._size == 512 else 25)

    def recall(self):
        """Software Recall: copy EEPROM to SRAM, then wait TRECALL (2 ms / 5 ms)."""
        self._control.write_reg(self._REG_COMMAND, self._CMD_RECALL)
        _sleep_ms(2 if self._size == 512 else 5)
