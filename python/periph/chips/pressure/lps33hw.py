from .lps22hb import LPS22HBFull, LPS22HBMinimal


class LPS33HWMinimal(LPS22HBMinimal):
    """LPS33HW water-resistant MEMS absolute pressure sensor — minimal interface.

    Provides calibrated pressure (Pa) and temperature (°C) readings with no
    configuration beyond the connection. I²C address is 0x5C (SA0=GND) or
    0x5D (SA0=VDD).

    The LPS33HW is register- and wire-compatible with the LPS22HB, so this
    class only changes the chip name used in error messages.

    Default configuration (baked in at construction):
        - ODR = 1 Hz (CTRL_REG1 = 0x12)
        - BDU = 1 (block data update — prevents reading pressure bytes from
          different samples)
        - EN_LPFP = 0 (LPF disabled)
        - IF_ADD_INC = 1 (auto-increment, kept from reset default)

    Args:
        connection: RegisterConnection (I²C or SMBus) pointing at the device.
    """

    _NAME = 'LPS33HW'


class LPS33HWFull(LPS22HBFull, LPS33HWMinimal):
    """LPS33HW full interface — extends LPS33HWMinimal with configuration,
    one-shot, FIFO, interrupt, AUTOZERO/AUTORIFP, reset, and reboot.

    Args:
        connection: RegisterConnection (I²C or SMBus) pointing at the device.
    """
