"""
SPS30 particulate matter sensor sigrok protocol decoder.

Stacks on the i2c decoder and matches the fixed address 0x69. The SPS30 uses a pointer protocol
(specs/gas/sps30.md): a write carries a 16-bit pointer address ("set pointer"), optionally
followed by data words each with a CRC-8; a separate read returns 16-bit words, each followed by
a CRC-8 (polynomial 0x31, init 0xFF). The pointer itself carries no CRC. Annotated:

  - every pointer by name (START_MEASUREMENT 0x0010, STOP_MEASUREMENT 0x0104,
    READ_DATA_READY 0x0202, READ_MEASURED_VALUES 0x0300, AUTO_CLEANING_INTERVAL 0x8004,
    START_FAN_CLEANING 0x5607, ARTICLE_CODE 0xD025, SERIAL_NUMBER 0xD033, RESET 0xD304), with
    the start-measurement argument (0x03 = float output) and a written cleaning interval decoded
  - read responses by the preceding pointer: the data-ready flag, the ten measured values
    (PM1.0/PM2.5/PM4.0/PM10 in ug/m3, number concentrations in 1/cm3, typical particle size in
    um), the cleaning interval and the article code / serial number strings, with the CRC of
    every word checked

Warnings are raised for CRC errors, measured-value reads closer than 1 s apart (faster than the
sampling interval; needs the sample rate), a fan-cleaning command while the measurement is known
to be stopped (the state is not tracked across captures) and reads longer than the documented
size. The SPS30 has no bus-checked timing constraint with a datasheet start/end pair, so no
conformance annotation pair is emitted (see specs/gas/sps30_timing.conf). OUTPUT_PYTHON emits
('COMMAND', (pointer, [data words])), ('READ', (pointer, [words])) and ('MEASUREMENT', dict).
"""

from .pd import Decoder
