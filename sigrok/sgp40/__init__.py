"""
SGP40 MOx VOC sensor sigrok protocol decoder.

Stacks on the i2c decoder and matches the fixed address 0x59, plus the general-call soft reset
(0x06 written to address 0x00). The SGP40 uses a command protocol (specs/gas/sgp40.md): a write
carries a 16-bit command, optionally followed by parameter words each with a CRC-8; a separate
read returns 16-bit words, each followed by a CRC-8 (polynomial 0x31, init 0xFF). Commands carry
no CRC themselves. Annotated:

  - every command by name (MEASURE_RAW 0x260F, SELF_TEST 0x280E, HEATER_OFF 0x3615,
    GET_SERIAL_NUMBER 0x3682) and the general-call soft reset; the MEASURE_RAW parameters are
    decoded as relative humidity (%RH) and temperature (deg C) from their ticks, with the CRC of
    every word checked
  - read responses by the preceding command: the raw VOC signal (SRAW_VOC ticks), the self-test
    result (0xD4 passed / 0x4B failed) and the 48-bit serial number, with the CRC of every word
    checked

Warnings are raised for CRC errors, a CRC byte appended to a command, a read header issued
earlier than the command's duration after the write (needs the sample rate; the sensor NACKs it),
a second read of one result (the data can be read only once) and measurement commands issued
closer than 0.5 s apart (needs the sample rate). The SGP40 has no bus-checked timing constraint
with a datasheet start/end pair, so no conformance annotation pair is emitted (see
specs/gas/sgp40_timing.conf). OUTPUT_PYTHON emits ('COMMAND', (command, [parameter words])),
('READ', (command, [words])), ('VOC_RAW', dict) and ('SOFT_RESET', None).
"""

from .pd import Decoder
