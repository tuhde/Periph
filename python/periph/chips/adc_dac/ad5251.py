"""AD5251 — Dual 64-position I²C digital potentiometer with EEMEM (Analog Devices).

Two independent 3-terminal potentiometers (A, W, B) usable as voltage
dividers or 2-terminal rheostats. End-to-end resistance RAB is 50 kΩ.
Each wiper (RDAC) can be stored in nonvolatile memory (EEMEM) and is restored at power-on; until a value is stored the wipers power
up at midscale (32). The chip also has 12 bytes of user EEMEM, quick
commands (±1 step, ±6 dB, store, restore, reset) and a factory-stored RAB
tolerance per channel. The I²C address is 0x2C–0x2F (AD1, AD0 pins). The same
driver file is used on MicroPython, CircuitPython, and Linux hosts.

The chip has no register map: the instruction byte works as a one-byte
register pointer, so the driver uses a RegisterConnection with
``reg_bytes`` = 1. Quick commands are single-byte writes. A write to EEMEM
(store, user EEMEM write, reset) starts a ≈ 26 ms internal cycle during which
the chip does not acknowledge; the driver polls with the harmless NOP quick
command until it answers.

Args:
    connection: RegisterConnection (I²C or SMBus) pointing at the device
        (0x2C–0x2F).

The AD5251 is the 64-position version of the AD5252 (same instruction set,
quick commands and EEMEM), so this module reuses the AD5252 driver.
"""

from .ad5252 import AD5252Minimal, AD5252Full

I2C_ADDRESS = 0x2C


class AD5251Minimal(AD5252Minimal):
    """AD5251 dual digital potentiometer — minimal interface.

    Sets and reads back the wiper position, or the wiper-to-B resistance, of
    either channel. Defaults: RAB = 50 kΩ, RW = 75 Ω; the wipers are at their
    power-on value (EEMEM or midscale 32).

    Args:
        connection: RegisterConnection (I²C or SMBus) pointing at the device.
        r_ab: End-to-end resistance RAB in ohms (default 50000.0).
        r_wiper: Wiper resistance RW in ohms (default 75.0).
    """

    _NAME = 'AD5251'
    _POSITIONS = 64

    def __init__(self, connection, r_ab=50000.0, r_wiper=75.0):
        """Initialize AD5251Minimal; performs no I²C traffic.

        Args:
            connection: RegisterConnection pointing at the device.
            r_ab: End-to-end resistance RAB in ohms.
            r_wiper: Wiper resistance RW in ohms.
        """
        super().__init__(connection, r_ab, r_wiper)


class AD5251Full(AD5252Full, AD5251Minimal):
    """AD5251 full interface — extends Minimal with ratio and W–A helpers,
    quick commands (±1 step, ±6 dB), EEMEM store/restore/reset, user EEMEM and
    the factory RAB tolerance.

    Args:
        connection: RegisterConnection (I²C or SMBus) pointing at the device.
        r_ab: End-to-end resistance RAB in ohms (default 50000.0).
        r_wiper: Wiper resistance RW in ohms (default 75.0).
    """
