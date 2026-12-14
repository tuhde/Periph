from .charlcd_base import CharLcd4BitConnection


class PCF8574CharLcdConnection(CharLcd4BitConnection):
    """Character LCD behind a PCF8574 I2C backpack.

    Each byte written to the expander sets all eight outputs, so one instruction or data byte
    is one I2C write transaction of 4 bytes (5 when RS changes).

    Args:
        connection: I2C Connection addressed to the expander (0x27 PCF8574, 0x3F PCF8574A).
        rs, rw, e, backlight, d4, d5, d6, d7: Expander bit number (0..7) of each signal; the
            defaults match the common backpacks. R/W is always written 0.
    """

    has_backlight = True

    def __init__(self, connection, rs=0, rw=1, e=2, backlight=3, d4=4, d5=5, d6=6, d7=7):
        self._connection = connection
        self._rs_mask = 1 << rs
        self._e_mask = 1 << e
        self._bl_mask = 1 << backlight
        self._data_masks = (1 << d4, 1 << d5, 1 << d6, 1 << d7)
        self._rs = None             # RS level on the expander outputs, None = unknown
        self._backlight = True

    def _byte(self, nibble, rs):
        value = self._rs_mask if rs else 0
        if self._backlight:
            value |= self._bl_mask
        for i in range(4):
            if nibble & (1 << i):
                value |= self._data_masks[i]
        return value

    def write(self, value, rs):
        """Send one instruction or data byte as two nibbles in a single I2C transaction.

        Args:
            value: The byte, 0x00 .. 0xFF.
            rs: False = instruction, True = data.
        """
        rs = bool(rs)
        high = self._byte((value >> 4) & 0x0F, rs)
        low = self._byte(value & 0x0F, rs)
        data = [high | self._e_mask, high, low | self._e_mask, low]
        if rs != self._rs:
            data.insert(0, high)    # RS setup time before E rises
        self._rs = rs
        self._connection.write(bytes(data))

    def set_backlight(self, on):
        """Switch the backlight at once, keeping RS and holding E low.

        Args:
            on: True = backlight on.
        """
        self._backlight = bool(on)
        self._connection.write(bytes((self._byte(0, self._rs),)))

    def _idle(self):
        self._rs = False
        self._connection.write(bytes((self._byte(0, False),)))

    def _strobe(self, nibble):
        value = self._byte(nibble, False)
        self._connection.write(bytes((value | self._e_mask, value)))
