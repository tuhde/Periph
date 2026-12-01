"""
SGP30 MOx gas sensor (TVOC, CO2eq) sigrok protocol decoder.

Stacks on the i2c decoder and matches the fixed address 0x58, plus the general-call soft reset
(0x06 written to address 0x00). The SGP30 uses a command protocol (specs/gas/sgp30.md): a write
carries a 16-bit command, optionally followed by parameter words each with a CRC-8; a separate
read returns 16-bit words, each followed by a CRC-8 (polynomial 0x31, init 0xFF). Annotated:

  - every command by name (Init_air_quality, Measure_air_quality, Get_baseline, Set_baseline,
    Set_humidity, Measure_test, Get_feature_set_version, Measure_raw_signals, Get_serial_id)
    and the general-call soft reset, with the parameters decoded and their CRCs checked
    (Set_humidity in g/m3, Set_baseline as TVOC and CO2eq words)
  - read responses by the preceding command: CO2eq (ppm) and TVOC (ppb), baseline words, raw
    H2 and ethanol signals, feature set, 48-bit serial ID and the self-test result, with the
    CRC of every word checked

Warnings are raised for CRC errors, Measure_air_quality repeated at an interval other than
about 1 s (0.8-1.2 s; needs the sample rate), a read header issued earlier than the measurement
duration after its command (needs the sample rate), Set_baseline without a preceding
Init_air_quality and Measure_test after Init_air_quality. The SGP30 has no bus-checked timing
constraint with a datasheet start/end pair, so no conformance annotation pair is emitted (see
specs/gas/sgp30_timing.conf). OUTPUT_PYTHON emits ('COMMAND', (command, [parameter words])),
('READ', (command, [words])), ('AIR_QUALITY', dict) and ('SOFT_RESET', None).
"""

from .pd import Decoder
