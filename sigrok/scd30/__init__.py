"""
SCD30 NDIR CO2, temperature and humidity sensor module sigrok protocol decoder.

Stacks on the i2c decoder and matches the fixed address 0x61. The SCD30 uses a command protocol
(specs/gas/scd30.md): a write carries a 16-bit command, optionally followed by a 16-bit argument
and its CRC-8; a separate read returns 16-bit words, each followed by a CRC-8 (polynomial 0x31,
init 0xFF). Annotated:

  - every command by name (start / stop continuous measurement, measurement interval, data-ready
    status, read measurement, ASC, forced recalibration, temperature offset, altitude, firmware
    version, soft reset) with the argument decoded and its CRC checked (interval in s, ambient
    pressure in mbar, ASC on/off, FRC reference in ppm, temperature offset in K, altitude in m)
  - read responses by the preceding command: data-ready flag, interval, ASC state, FRC value,
    temperature offset, altitude, firmware version and the 18-byte measurement decoded into CO2
    (ppm), temperature (C) and humidity (%RH), with the CRC of every word checked

Warnings are raised for CRC errors, a measurement read without a preceding data-ready status of
1, a read issued less than 3 ms after its command (needs the sample rate), interval values
outside 2-1800 s and other out-of-range arguments. The SCD30 has no bus-checked timing
constraint with a datasheet start/end pair, so no conformance annotation pair is emitted (see
specs/gas/scd30_timing.conf). OUTPUT_PYTHON emits ('COMMAND', (command, argument or None)),
('READ', (command, [words])) and ('MEASUREMENT', dict).
"""

from .pd import Decoder
