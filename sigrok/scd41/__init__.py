"""
SCD41 photoacoustic CO2, temperature and humidity sensor sigrok protocol decoder.

Stacks on the i2c decoder and matches the fixed address 0x62. The SCD41 uses a command protocol
(specs/gas/scd41.md): a write carries a 16-bit command, optionally followed by a 16-bit argument
and its CRC-8; a separate read returns 16-bit words, each followed by a CRC-8 (polynomial 0x31,
init 0xFF). Annotated:

  - every command by name (start / stop periodic and low-power periodic measurement, read
    measurement, data-ready status, temperature offset, altitude, ambient pressure, ASC, forced
    recalibration, persist settings, serial number, self test, factory reset, reinit, single-shot
    measurement and the temperature/humidity-only single shot) with the
    argument decoded and its CRC checked (temperature offset in K, altitude in m, ambient
    pressure in hPa and Pa, ASC on/off, FRC target in ppm)
  - read responses by the preceding command: data-ready status (11 low bits), temperature
    offset, altitude, ASC state, serial number (48 bit), FRC correction, self-test result and the
    9-byte measurement decoded into CO2 (ppm), temperature (C) and humidity (%RH), with the CRC
    of every word checked

Warnings are raised for CRC errors, commands that are not allowed while a periodic measurement
runs (anything but read_measurement, get_data_ready_status, stop_periodic_measurement and
set_ambient_pressure), a read issued earlier than the command execution time after its command
or a command sent before a single-shot measurement has finished (5 s / 50 ms; both need the
sample rate), and a failed forced recalibration (0xFFFF). The SCD41 has no
bus-checked timing constraint with a datasheet start/end pair, so no conformance annotation pair
is emitted (see specs/gas/scd41_timing.conf). OUTPUT_PYTHON emits ('COMMAND', (command,
argument or None)), ('READ', (command, [words])) and ('MEASUREMENT', dict).
"""

from .pd import Decoder
