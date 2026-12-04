"""
MLX90632 far-infrared thermometer (Melexis) sigrok protocol decoder.

Decoder id mlx90632 (libsigrokdecode ships no decoder of that name).

Stacks on the i2c decoder. Recognizes the slave addresses 0x3A and 0x3B and
the general-call reset (0x06 to address 0x00). Registers are 16-bit
big-endian words at 16-bit addresses: write = [SA+W][addr_hi][addr_lo]
[data_hi][data_lo]..., read = [SA+W][addr_hi][addr_lo][Sr][SA+R][data]...,
bursts auto-increment by one word.

Annotates every word by register name (EEPROM IDs, calibration constants,
customer area, EE_MEAS_1/2, REG_I2C_CMD, REG_CONTROL, REG_STATUS, RAM_1-60);
decodes REG_CONTROL (mode, meas_select, soc, sob) and REG_STATUS
(new_data, cycle_position, brown_out, eeprom_busy, device_busy) on the
status row, the scaled calibration constants and the EE_MEAS refresh rate,
and the signed RAM words. Once the calibration block has been read in the
capture, each complete RAM set (RAM_4-RAM_9, or RAM_52-RAM_60 in the
extended range) yields the object and ambient temperature (emissivity 1.0)
on the temperature row.

Warns on a REG_CONTROL write whose meas_select is neither 0x00 nor 0x11, on
every EEPROM write (and on one without the 0x554C unlock), on an access
within 150 µs after a reset command, and on a RAM set read again without
new_data having been cleared in between.

No timing annotation pair is emitted: specs/temperature/mlx90632_timing.conf
defines no conformance checks.
"""

from .pd import Decoder
