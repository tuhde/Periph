from .bmp085 import BMP085Full, BMP085Minimal


class BMP180Minimal(BMP085Minimal):
    """BMP180 piezo-resistive pressure + temperature sensor — minimal interface.

    Provides calibrated temperature (°C) and pressure (Pa) readings with no
    configuration beyond the connection. The BMP180 has a fixed I²C address (0x77)
    and no programmable address pin; only one BMP180 can exist on a single bus.

    The BMP180 is the function-compatible successor of the BMP085 (same
    registers, chip ID, calibration layout and compensation), so this class only
    changes the chip name used in error messages.

    Default configuration (baked in at construction):
        - OSS = 0 (Ultra Low Power, 4.5 ms conversion)

    Args:
        connection: RegisterConnection (I²C or SMBus) pointing at the device.
    """

    _NAME = 'BMP180'


class BMP180Full(BMP085Full, BMP180Minimal):
    """BMP180 full interface — extends BMP180Minimal with oversampling control and altitude helpers.

    Adds oversampling mode selection and altitude / sea-level pressure conversion
    convenience methods.

    OSS constants:
        OSS_ULP            — Ultra Low Power (oss=0, 4.5 ms)
        OSS_STANDARD       — Standard (oss=1, 7.5 ms)
        OSS_HIGH_RES       — High Resolution (oss=2, 13.5 ms)
        OSS_ULTRA_HIGH_RES — Ultra High Resolution (oss=3, 25.5 ms)

    Args:
        connection: RegisterConnection (I²C or SMBus) pointing at the device.
        oss: Oversampling mode 0–3 (default 0 = ULP).
    """
