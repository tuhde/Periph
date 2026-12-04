"""
MLX90640 32 x 24 far-infrared thermal array (Melexis) sigrok protocol decoder.

Decoder id mlx90640 (libsigrokdecode ships no decoder of that name).

Stacks on the i2c decoder. Matches the slave address 0x33 and the address
given in the 'address' option. Registers are 16-bit big-endian words at
16-bit addresses: write = [SA+W][addr_hi][addr_lo][data_hi][data_lo]...,
read = [SA+W][addr_hi][addr_lo][Sr][SA+R][data]..., bursts auto-increment by
one word.

Annotates every word by memory region: RAM pixels (pixel index, row, column,
signed raw value), the auxiliary RAM words by name (Ta_Vbe, CP subpage 0/1,
GAIN, Ta_PTAT, VDDpix), the EEPROM calibration words by name (and the
per-pixel calibration words by pixel index), the status register (new_data,
last_subpage, en_overwrite, start_of_measurement), control register 1 (reading
pattern, resolution, refresh rate, subpage controls), the I2C configuration
register, control register 2 and the I2C address register.

Warns on a RAM read without a preceding new_data = 1 status read, on a
subpage read that is not followed by a new_data clear before the next RAM
read, on an EEPROM write without a preceding erase (0x0000) of the same
word, and on writes to reserved or read-only addresses.

No timing annotation pair is emitted: specs/temperature/mlx90640_timing.conf
defines no conformance checks.
"""

from .pd import Decoder
