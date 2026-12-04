"""Unit test for the MLX90640 — runs without hardware using the I2C mock.

Models the chip as 16-bit words at 16-bit addresses (burst reads
auto-increment by word; clearing ``new_data`` makes the other subpage
available). The EEPROM holds the calibration words of datasheet Table 12 and
every pixel word of pixel (12, 16); the RAM holds the input data of Table 11.

Verifies the restored parameters of the datasheet worked example (section
11.2: Vdd ≈ 3.319 V, Ta ≈ 39.184 °C, offset −75, Kta 0.005126953125, Kv 0.5,
α 1.26223e-7, CP offsets −75/−77, α_CP, KsTa, KsTo, corner temperatures),
the To of pixel (12, 16), chunked EEPROM/RAM reads, subpage handling, failed
and outlier pixels, the control-register settings, emissivity, reflected
temperature, the guarded EEPROM address write and raw register access.

The datasheet prints To = 80.36 °C for pixel (12, 16), but that number uses
pix_OS_CP_SP1 = 21.63, an arithmetic slip (its own formula gives 25.78). The
pixel belongs to subpage 0 in chess mode; with that subpage's compensation
pixel (25.67, as the datasheet computes it) and α_CP_SP0 the same steps give
80.153 °C.
"""

import math

from periph.connection.i2c_mock import I2CConnectionMock
from periph.chips.temperature import mlx90640
from periph.chips.temperature.mlx90640 import MLX90640Minimal, MLX90640Full, MLX90640Error

mlx90640._delay_ms = lambda ms: None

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


def close(a, b, tol):
    return abs(a - b) <= tol


# Datasheet Table 12, EEPROM 0x2410-0x243F.
CAL = [0x4210, 0xFFBB, 0x0202, 0xF202, 0xF2F2, 0xE2E2, 0xD1E1, 0xB1D1,
       0xF10F, 0xF00F, 0xE0EF, 0xE0EF, 0xE1E1, 0xF3F2, 0xF404, 0xE504,
       0x79A6, 0x2F44, 0xFFDD, 0x2210, 0x3333, 0x2233, 0xEF01, 0x9ACC,
       0xEEDC, 0x10FF, 0x2221, 0x3333, 0x2333, 0x0112, 0xEEFF, 0xBBDD,
       0x18EF, 0x2FF1, 0x5952, 0x9D68, 0x5454, 0x0994, 0x6956, 0x5354,
       0x2363, 0xE446, 0xFBB5, 0x044B, 0xF020, 0x9797, 0x9797, 0x2889]
PIXEL_WORD = 0x08A0      # pixel (12, 16): offset 2, alpha 10, Kta 0, no outlier
FAILED = 5               # EEPROM word 0x0000
OUTLIER = 100            # outlier flag set
EXAMPLE = 11 * 32 + 15   # pixel (12, 16), 1-based -> frame index 367

# Datasheet Table 11 (RAM words).
AUX = {0x0700: 0x4BF2, 0x0708: 0xFFCA, 0x070A: 0x1881, 0x0720: 0x06AF, 0x0728: 0xFFC8, 0x072A: 0xCCC5}


class WordMock(I2CConnectionMock):
    """MLX90640 model: 16-bit words, chunk-size log, alternating subpages."""

    def __init__(self):
        super().__init__(reg_bytes=2)
        self.words = {0x240C: 0x1901, 0x240F: 0xBE33, 0x800D: 0x1901, 0x8000: 0x0008}
        for i, v in enumerate(CAL):
            self.words[0x2410 + i] = v
        for p in range(768):
            self.words[0x2440 + p] = PIXEL_WORD
            self.words[0x0400 + p] = 609
        self.words[0x2440 + FAILED] = 0x0000
        self.words[0x2440 + OUTLIER] = PIXEL_WORD | 1
        self.words.update(AUX)
        self.auto_new_data = True
        self.read_sizes = []
        self.word_writes = []

    def write_read(self, data, n):
        self.writes.append(bytes(data))
        self.read_sizes.append(n)
        reg = int.from_bytes(data[:2], 'big')
        out = bytearray()
        for i in range(n // 2):
            v = self.words.get(reg + i, 0)
            out += bytes([v >> 8, v & 0xFF])
        return bytes(out)

    def write(self, data):
        data = bytes(data)
        self.writes.append(data)
        reg = int.from_bytes(data[:2], 'big')
        value = (data[2] << 8) | data[3]
        self.word_writes.append((reg, value))
        if reg == 0x8000:
            old = self.words[0x8000]
            if not value & 0x0008 and old & 0x0008:
                # new_data cleared: the other subpage completes next
                self.words[0x8000] = ((old ^ 1) & 0x0007) | (0x0008 if self.auto_new_data else 0)
            return
        self.words[reg] = value


def make(cls=MLX90640Full):
    c = WordMock()
    return c, cls(c)


def ram_of(c):
    return [mlx90640.to_signed(c.words.get(0x0400 + i, 0), 16) for i in range(832)]


# ---------------------------------------------------------------- init / restore
c, m = make(MLX90640Minimal)
check_true('init_reads_eeprom', any(w[:2] == b'\x24\x00' for w in c.writes))
check_true('init_chunked', max(c.read_sizes) <= 64)
check_true('init_no_writes', c.word_writes == [])

vdd, ta = m._vdd_ta(ram_of(c), 0x1901)
check_true('vdd_example', close(vdd, 3.3186237, 1e-6))
check_true('ta_example', close(ta, 39.184, 1e-3))
check_true('kvdd_vdd25', m._k_vdd == -3168 and m._vdd25 == -13056)
check_true('ptat_params', close(m._kv_ptat, 0.005371094, 1e-9) and m._kt_ptat == 42.25
           and m._v_ptat25 == 12273 and m._alpha_ptat == 9.0)
offset, alpha, kta, kv = m._pixel_params(EXAMPLE)
check_true('offset_example', offset == -75)
check_true('alpha_example', close(alpha, 1.26223312690854e-07, 1e-15))
check_true('kta_example', kta == 0.005126953125)
check_true('kv_example', kv == 0.5)
check_true('gain_ee', m._gain_ee == 6383)
check_true('ksta_tgc', m._ks_ta == -0.001953125 and m._tgc == 1.0)
check_true('corner_temps', m._ct == (-40.0, 0.0, 160.0, 320.0))
check_true('ksto', all(close(k, -0.00080108642578125, 1e-12) for k in m._ks_to))
check_true('cp_offsets', m._offset_cp == (-75, -77))
check_true('cp_alpha', close(m._alpha_cp[0], 4.07453626394272e-09, 1e-18)
           and close(m._alpha_cp[1], 3.85171006200835e-09, 1e-18))
check_true('cp_kta_kv', m._kta_cp == 0.00457763671875 and m._kv_cp == 0.5)
check_true('il_chess', m._il_chess == (1.25, 3.0, 0.125) and m._cal_chess)
check_true('resolution_ee', m._res_ee == 2)

# ---------------------------------------------------------------- frame
frame = m.read_frame()
check_true('frame_length', len(frame) == 768)
check_true('frame_example_pixel', close(frame[EXAMPLE], 80.153, 0.01))
check_true('frame_failed_nan', math.isnan(frame[FAILED]))
check_true('frame_all_valid', sum(1 for v in frame if v == v) == 767)
check_true('frame_clears_new_data', sum(1 for r, v in c.word_writes if r == 0x8000 and not v & 0x0008) == 2)
check_true('frame_ram_chunked', max(c.read_sizes) <= 64)
check_true('ambient', close(m.read_ambient(), 39.184, 1e-3))

c.auto_new_data = False
c.words[0x8000] = 0x0000
check_raises('new_data_timeout', m.read_frame, MLX90640Error)

c, m = make(MLX90640Minimal)
c.words[0x240A] = 0x0000
c.words[0x8000] = 0x0009
f2 = m.read_frame()
check_true('frame_order_independent', close(f2[EXAMPLE], 80.153, 0.01))

# ---------------------------------------------------------------- full
c, f = make()
sp, values = f.read_subpage()
check_true('subpage_number', sp == 0)
check_true('subpage_pixels', math.isnan(values[EXAMPLE - 1]) and close(values[EXAMPLE], 80.153, 0.01))
sp, values = f.read_subpage()
check_true('subpage_alternates', sp == 1 and not math.isnan(values[EXAMPLE - 1]) and math.isnan(values[EXAMPLE]))

check_true('read_pixel', close(f.read_pixel(11, 15), 80.153, 0.01))
check_raises('read_pixel_range', lambda: f.read_pixel(24, 0))
raw = f.read_raw()
check_true('read_raw', len(raw) == 832 and raw[810] == -13115 and raw[367] == 609)

c.words[0x8000] = 0x0009
check_true('data_ready_true', f.data_ready())
f.clear_data_ready()
check_true('clear_data_ready', c.word_writes[-1] == (0x8000, 0x0001))
c.words[0x8000] = 0x0000
check_true('data_ready_false', not f.data_ready())

f.set_refresh_rate(4)
check_true('set_refresh_rate', c.words[0x800D] == 0x1981)
check_true('get_refresh_rate', f.get_refresh_rate() == 4.0)
f.set_refresh_rate(0.5)
check_true('refresh_rate_min', c.words[0x800D] & 0x0380 == 0 and f.get_refresh_rate() == 0.5)
check_raises('refresh_rate_bad', lambda: f.set_refresh_rate(3))
f.set_refresh_rate(2)

f.set_resolution(16)
check_true('set_resolution', c.words[0x800D] == 0x1101 and f.get_resolution() == 16)
check_raises('resolution_bad', lambda: f.set_resolution(20))
vdd16, _ = f._vdd_ta(ram_of(c), c.words[0x800D])
check_true('resolution_correction', close(vdd16, (4 * -13115 + 13056) / -3168.0 + 3.3, 1e-9))
f.set_resolution(18)

f.set_chess_mode(False)
check_true('chess_off', c.words[0x800D] == 0x0901)
f.set_chess_mode(True)
check_true('chess_on', c.words[0x800D] == 0x1901)

f.set_subpage_mode('subpage1')
check_true('subpage1_mode', c.words[0x800D] == 0x1919)
f.set_subpage_mode('subpage0')
check_true('subpage0_mode', c.words[0x800D] == 0x1909)
f.set_subpage_mode('alternate')
check_true('alternate_mode', c.words[0x800D] == 0x1901)
check_raises('subpage_mode_bad', lambda: f.set_subpage_mode('both'))

f.set_emissivity(0.95)
check_true('emissivity_get', f.get_emissivity() == 0.95)
check_raises('emissivity_low', lambda: f.set_emissivity(0.05))
check_raises('emissivity_high', lambda: f.set_emissivity(1.1))
c.words[0x8000] = 0x0008
_, v95 = f.read_subpage()
check_true('emissivity_raises_to', v95[EXAMPLE] > 80.153 + 0.5)
f.set_emissivity(1.0)

f.set_reflected_temperature(None)
c.words[0x8000] = 0x0008
_, base = f.read_subpage()
f.set_emissivity(0.9)
f.set_reflected_temperature(60.0)
c.words[0x8000] = 0x0008
_, hot = f.read_subpage()
f.set_reflected_temperature(None)
c.words[0x8000] = 0x0008
_, shifted = f.read_subpage()
check_true('reflected_temperature', hot[EXAMPLE] < shifted[EXAMPLE])
f.set_emissivity(1.0)

c.words[0x8000] = 0x0000
f.step_measurement()
check_true('step_measurement', c.word_writes[-1] == (0x8000, 0x0020))

check_true('bad_pixels', f.bad_pixels() == [FAILED, OUTLIER])
c.words[0x8000] = 0x0008
plain = f.read_frame()
check_true('outlier_uncorrected', not math.isnan(plain[OUTLIER]) and math.isnan(plain[FAILED]))
f.correct_bad_pixels(True)
c.words[0x8000] = 0x0008
fixed = f.read_frame()
nb = [plain[FAILED - 1], plain[FAILED + 1], plain[FAILED + 32]]
check_true('failed_corrected', close(fixed[FAILED], sum(nb) / 3, 1e-9))
nb = [plain[OUTLIER - 32], plain[OUTLIER + 32], plain[OUTLIER - 1], plain[OUTLIER + 1]]
check_true('outlier_corrected', close(fixed[OUTLIER], sum(nb) / 4, 1e-9))
f.correct_bad_pixels(False)

check_raises('i2c_address_guard', lambda: f.set_i2c_address(0x34), RuntimeError)
check_raises('i2c_address_range', lambda: f.set_i2c_address(0x80, allow_eeprom_write=True))
del c.word_writes[:]
f.set_i2c_address(0x34, allow_eeprom_write=True)
check_true('i2c_address_write', c.word_writes == [(0x240F, 0x0000), (0x240F, 0xBE34)])

check_true('read_register', f.read_register(0x800D) == 0x1901)
f.write_register(0x800D, 0x1981)
check_true('write_register', c.words[0x800D] == 0x1981)
check_raises('write_register_eeprom', lambda: f.write_register(0x2410, 0))
check_raises('write_register_value', lambda: f.write_register(0x800D, 0x10000))

print('===DONE: {} passed, {} failed==='.format(passed, failed))
