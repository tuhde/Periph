"""Unit test for the MLX90632 — runs without hardware using the I2C mock.

Models the chip as 16-bit words at 16-bit addresses (burst reads
auto-increment by word). Verifies the calibration-constant assembly (low word
first, signed), the datasheet worked example (RAM_6 = 22500, RAM_9 = 23000,
Gb = 9.5 → AMB = 24086.738), the ambient polynomial, the iterative object
formula (round trip from a chosen object temperature), cycle-position
selection, the extended-range formula, brown_out/new_data handling, modes,
step measurements, the measurement-type routine, the guarded EEPROM
refresh-rate write, IDs, soft reset and raw register access.
"""

import math

from periph.connection.i2c_mock import I2CConnectionMock
from periph.chips.temperature import mlx90632
from periph.chips.temperature.mlx90632 import MLX90632Minimal, MLX90632Full, MLX90632Error

mlx90632._delay_ms = lambda ms: None

passed = 0
failed = 0


def check_true(label, condition):
    global passed, failed
    if condition:
        print('PASS', label)
        passed += 1
    else:
        print('FAIL', label)
        failed += 1


def check_raises(label, fn, exc=ValueError):
    global passed, failed
    try:
        fn()
    except exc:
        print('PASS', label)
        passed += 1
        return
    print('FAIL', label)
    failed += 1


def s32(address, value):
    value &= 0xFFFFFFFF
    return {address: value & 0xFFFF, address + 1: value >> 16}


# Constants of the Melexis mlx90632-library test fixture.
CAL = {}
for addr, val in ((0x240C, 0x00587F5B), (0x240E, 0x04A10289), (0x2410, -432392), (0x2412, 0x00001E0F),
                  (0x2424, 4859535), (0x2426, 5686508), (0x2428, 53855361), (0x242A, 42874149),
                  (0x242C, -14556410)):
    CAL.update(s32(addr, val))
CAL.update({0x242E: 9728, 0x242F: 10752, 0x2481: 16384, 0x2482: 0})


class WordMock(I2CConnectionMock):
    """MLX90632 model: 16-bit words, status/control side effects, EEPROM unlock."""

    def __init__(self, cal=None):
        super().__init__(reg_bytes=2)
        self.words = dict(CAL if cal is None else cal)
        self.words.update({0x2405: 0x1111, 0x2406: 0x2222, 0x2407: 0x3333, 0x2409: 0x0105,
                           0x24E1: 0x820D, 0x24E2: 0x821D,
                           0x3001: 0x0006, 0x3FFF: 0x0000})
        self.unlocked = False
        self.ee_writes = []
        self.resets = 0
        self.soc_count = 0
        self.auto_new_data = True

    def set_ram(self, n, values):
        for i, v in enumerate(values):
            self.words[0x4000 + n - 1 + i] = v & 0xFFFF

    def write_read(self, data, n):
        self.writes.append(bytes(data))
        addr = (data[0] << 8) | data[1]
        out = bytearray()
        for i in range(n // 2):
            w = self.words.get(addr + i, 0)
            out += bytes([w >> 8, w & 0xFF])
        return bytes(out)

    def write(self, data):
        data = bytes(data)
        self.writes.append(data)
        addr = (data[0] << 8) | data[1]
        value = (data[2] << 8) | data[3]
        if addr == 0x3005:
            if value == 0x0006:
                self.resets += 1
                self.words[0x3001] = 0x0006
                self.words[0x3FFF] &= ~0x0100
            elif value == 0x554C:
                self.unlocked = True
            return
        if 0x2400 <= addr <= 0x24FF:
            assert self.unlocked, 'EEPROM write without unlock'
            assert (self.words[0x3001] & 0x0006) == 0, 'EEPROM write outside halt'
            self.unlocked = False
            self.ee_writes.append((addr, value))
            self.words[addr] = value
            return
        if addr == 0x3001 and value & 0x0008:
            self.soc_count += 1
            value &= ~0x0008
            if self.auto_new_data:
                self.words[0x3FFF] |= 0x0001
        self.words[addr] = value

    def status_writes(self):
        return [(w[2] << 8) | w[3] for w in self.writes if len(w) == 4 and w[:2] == b'\x3f\xff']


def preprocess(num, amb_raw, ref_raw, k):
    return ((num / 12.0) / (ref_raw + k * amb_raw / 12.0)) * 2 ** 19


# --- worked example (datasheet 11.1.4) -----------------------------------
amb_ex = preprocess(22500, 22500, 23000, 9.5)
check_true('worked_example_amb', abs(amb_ex - 24086.738) < 0.001)

cal_id = dict(CAL)
cal_id.update(s32(0x240C, 0))                 # P_R = 0
cal_id.update(s32(0x240E, 1 << 20))           # P_G = 1
cal_id.update(s32(0x2410, 0))                 # P_T = 0
cal_id.update(s32(0x2412, 0))                 # P_O = 0
c = WordMock(cal_id)
c.set_ram(4, [0, 0, 22500, 0, 0, 23000])
m = MLX90632Minimal(c)
c.words[0x3FFF] |= 0x0005
check_true('worked_example_ambient', abs(m.read()[1] - 24086.738) < 0.001)

# --- init ----------------------------------------------------------------
c = WordMock()
c.words[0x3FFF] = 0x0001                      # stale new_data
m = MLX90632Minimal(c)
check_true('init_brown_out_set', c.words[0x3FFF] & 0x0100 != 0)
check_true('init_new_data_cleared', c.words[0x3FFF] & 0x0001 == 0)
check_true('init_no_control_write', not any(w[:2] == b'\x30\x01' and len(w) == 4 for w in c.writes))
check_true('constants_signed_low_word_first',
           abs(m._p_t - (-432392 / 2 ** 44)) < 1e-20 and abs(m._ga - (-14556410 / 2 ** 36)) < 1e-15
           and abs(m._p_r - 0x00587F5B / 256) < 1e-9)
check_true('constants_16bit', abs(m._gb - 9.5) < 1e-12 and abs(m._ka - 10.5) < 1e-12 and m._ha == 1.0)

c2 = WordMock()
c2.words[0x3FFF] = 0x0200                     # EEPROM never ready
check_raises('eeprom_busy_timeout', lambda: MLX90632Minimal(c2), MLX90632Error)

# --- ambient + object round trip -----------------------------------------
P_R, P_G, P_T, P_O = 0x00587F5B / 256, 0x04A10289 / 2 ** 20, -432392 / 2 ** 44, 0x1E0F / 256
Ea, Eb, Fa, Fb, Ga = 4859535 / 2 ** 16, 5686508 / 256, 53855361 / 2 ** 46, 42874149 / 2 ** 36, -14556410 / 2 ** 36
RAM6, RAM9 = 19874, 23030
AMB = preprocess(RAM6, RAM6, RAM9, 9.5)
TA_EXPECTED = P_O + (AMB - P_R) / P_G + P_T * (AMB - P_R) ** 2
TA_DUT = (AMB - Eb) / Ea + 25


def raw_s_for(to_c, eps=1.0, fa=Fa):
    alpha = eps * fa * (1 + Ga * (to_c - 25) + Fb * (TA_DUT - 25))
    sto = alpha * ((to_c + 273.15) ** 4 - (TA_DUT + 273.15) ** 4)
    return sto / 2 ** 19 * 12 * (RAM9 + 10.5 * RAM6 / 12)


s1 = raw_s_for(36.6)
s2 = raw_s_for(60.0)
c.words[0x3FFF] |= 0x0001 | (1 << 2)          # new data, cycle position 1
c.set_ram(4, [int(s1), int(s1) + 1, RAM6, int(s2), int(s2) + 1, RAM9])
obj, amb = m.read()
check_true('ambient_polynomial', abs(amb - TA_EXPECTED) < 1e-9)
check_true('object_round_trip_pos1', abs(obj - 36.6) < 0.02)
check_true('read_clears_new_data', c.words[0x3FFF] & 0x0001 == 0 and c.words[0x3FFF] & 0x0100 != 0)
c.words[0x3FFF] = (c.words[0x3FFF] & ~0x7C) | 0x0001 | (2 << 2)
check_true('object_round_trip_pos2', abs(m.read()[0] - 60.0) < 0.02)

c.words[0x3FFF] &= ~0x0001
c.auto_new_data = False
check_raises('new_data_timeout', m.read, MLX90632Error)
c.auto_new_data = True

# --- Full ----------------------------------------------------------------
c = WordMock()
f = MLX90632Full(c)
c.set_ram(4, [int(s1), int(s1) + 1, RAM6, int(s1), int(s1) + 1, RAM9])
c.words[0x3FFF] |= 0x0001 | (1 << 2)
check_true('read_object', abs(f.read_object() - 36.6) < 0.02)
c.words[0x3FFF] |= 0x0001
check_true('read_ambient', abs(f.read_ambient() - TA_EXPECTED) < 1e-9)
check_true('read_raw', f.read_raw() == [int(s1), int(s1) + 1, RAM6, int(s1), int(s1) + 1, RAM9])
c.set_ram(4, [-5, 0, 0, 0, 0, 0])
check_true('read_raw_signed', f.read_raw()[0] == -5)

c.words[0x3FFF] = (c.words[0x3FFF] & ~0x7C) | 0x0001 | (2 << 2)
check_true('new_data_true', f.new_data() is True)
check_true('cycle_position', f.cycle_position() == 2)
f.clear_new_data()
check_true('new_data_cleared', f.new_data() is False and c.words[0x3FFF] & 0x0100 != 0)

check_true('emissivity_default', f.get_emissivity() == 1.0)
f.set_emissivity(0.95)
check_true('emissivity_set', f.get_emissivity() == 0.95)
check_raises('emissivity_low', lambda: f.set_emissivity(0.05))
check_raises('emissivity_high', lambda: f.set_emissivity(1.1))

c.set_ram(4, [int(raw_s_for(36.6, 0.95))] * 2 + [RAM6] + [int(raw_s_for(36.6, 0.95))] * 2 + [RAM9])
c.words[0x3FFF] |= 0x0001 | (1 << 2)
check_true('emissivity_applied', abs(f.read_object() - 36.6) < 0.03)
f.set_emissivity(1.0)

for name, bits in (('halt', 0), ('sleep_step', 2), ('step', 4), ('continuous', 6)):
    f.set_mode(name)
    check_true('mode_' + name, c.words[0x3001] & 0x0006 == bits)
check_raises('mode_invalid', lambda: f.set_mode('burst'))

f.set_mode('step')
c.set_ram(4, [int(s1), int(s1) + 1, RAM6, int(s1), int(s1) + 1, RAM9])
c.soc_count = 0
obj, amb = f.measure_once()
check_true('measure_once_two_soc', c.soc_count == 2)
check_true('measure_once_values', abs(obj - 36.6) < 0.02 and abs(amb - TA_EXPECTED) < 1e-9)
check_true('measure_once_mode_kept', c.words[0x3001] & 0x0006 == 4)

# Extended range: same object temperature through the extended formula.
f.set_mode('continuous')
c.resets = 0
f.set_measurement_type(True)
check_true('ext_reset_sent', c.resets == 1)
check_true('ext_meas_select', (c.words[0x3001] >> 4) & 0x1F == 0x11)
check_true('ext_mode_restored', c.words[0x3001] & 0x0006 == 6)
check_true('ext_brown_out_after_reset', c.words[0x3FFF] & 0x0100 != 0)
s_ext = raw_s_for(36.6, 1.0, Fa / 2)
# RAM_52..RAM_60: (52 - 53 - 55 + 56)/2 + 58 + 59 = S
half = int(s_ext / 2)
c.set_ram(52, [200, 100, RAM6, 50, 150, RAM9, half, int(s_ext) - half - 100, 0])
c.words[0x3FFF] |= 0x0001
obj, amb = f.read()
check_true('ext_ambient', abs(amb - TA_EXPECTED) < 1e-9)
check_true('ext_object', abs(obj - 36.6) < 0.02)
check_true('ext_read_raw_len', len(f.read_raw()) == 9)
f.set_measurement_type(False)
check_true('medical_meas_select', (c.words[0x3001] >> 4) & 0x1F == 0x00 and len(f.read_raw()) == 6)

# Refresh rate (EEPROM).
check_true('get_refresh_rate', f.get_refresh_rate() == 2.0)
check_raises('refresh_rate_guard', lambda: f.set_refresh_rate(8), RuntimeError)
check_true('refresh_guard_no_write', c.ee_writes == [])
check_raises('refresh_rate_invalid', lambda: f.set_refresh_rate(3, allow_eeprom_write=True))
f.set_refresh_rate(8, allow_eeprom_write=True)
check_true('refresh_erase_then_write',
           c.ee_writes == [(0x24E1, 0), (0x24E1, 0x840D), (0x24E2, 0), (0x24E2, 0x841D)])
check_true('refresh_mode_restored', c.words[0x3001] & 0x0006 == 6)
check_true('get_refresh_rate_new', f.get_refresh_rate() == 8.0)
c.ee_writes = []
f.set_refresh_rate(8, allow_eeprom_write=True)
check_true('refresh_unchanged_no_write', c.ee_writes == [])
f.set_refresh_rate(0.5, allow_eeprom_write=True)
check_true('get_refresh_rate_half', f.get_refresh_rate() == 0.5)

check_true('product_code', f.product_code() == 0x0105)
check_true('chip_id', f.chip_id() == (0x1111, 0x2222, 0x3333))

c.resets = 0
c.words[0x3001] = 0x0116
f.soft_reset()
check_true('soft_reset_cmd', c.resets == 1 and c.words[0x3001] == 0x0006)
check_true('soft_reset_brown_out', c.words[0x3FFF] & 0x0100 != 0)

check_true('read_register', f.read_register(0x2409) == 0x0105)
f.write_register(0x24C0 + 0x100, 0x1234)
check_true('write_register', c.words[0x25C0] == 0x1234)
check_raises('write_register_eeprom', lambda: f.write_register(0x24C0, 1))
check_raises('write_register_value', lambda: f.write_register(0x3001, 0x10000))

print('===DONE: {} passed, {} failed==='.format(passed, failed))
raise SystemExit(0 if failed == 0 else 1)
