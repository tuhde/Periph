from .charlcd_base import CharLcdConnection


class I2CCharLcdConnection(CharLcdConnection):
    """Character LCD controller with a native I2C interface (AiP31068, RW1063, ST7032).

    Every byte is one I2C write of [control, value]: control 0x00 = instruction, 0x40 = data.
    No backlight line.

    Args:
        connection: I2C Connection addressed to the controller (0x3E AiP31068 / ST7032,
            0x3C .. 0x3F RW1063), at most 400 kHz.
    """

    def __init__(self, connection):
        self._connection = connection

    def write(self, value, rs):
        """Send one instruction or data byte.

        Args:
            value: The byte, 0x00 .. 0xFF.
            rs: False = instruction, True = data.
        """
        self._connection.write(bytes((0x40 if rs else 0x00, value & 0xFF)))
