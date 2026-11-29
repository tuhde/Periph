import sys

from periph.connection.i2c_mock import I2CConnectionMock
from periph.chips.comms.tea5767 import TEA5767Full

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


# Bit constants mirrored from python/periph/chips/comms/tea5767.py (private
# there, re-declared here to build expected values).
MUTE, SM = 0x80, 0x40
SUD, HLSI, MS, MR, ML, SWP1 = 0x80, 0x10, 0x08, 0x04, 0x02, 0x01
SWP2, STBY, BL, XTAL, SMUTE, HCC, SNC, SI = 0x80, 0x40, 0x20, 0x10, 0x08, 0x04, 0x02, 0x01
PLLREF, DTC = 0x80, 0x40
RF, BLF, STEREO = 0x80, 0x40, 0x80

# Datasheet example: 100 MHz, high side, 32.768 kHz -> N = 12234 = 0x2FCA.
INIT = bytes([0x2F, 0xCA, 0x50, 0x1E, 0x00])


def status(pll, rf=True, blf=False, stereo=False, if_count=0x37, level=0):
    b1 = (RF if rf else 0) | (BLF if blf else 0) | ((pll >> 8) & 0x3F)
    return bytes([b1, pll & 0xFF, (STEREO if stereo else 0) | if_count, level << 4, 0x00])


def new_sensor():
    conn = I2CConnectionMock()
    conn.queue_read(status(0x2FCA))
    return conn, TEA5767Full(conn)


def with_pll(w, pll):
    w = bytearray(w)
    w[0] = (w[0] & 0xC0) | (pll >> 8)
    w[1] = pll & 0xFF
    return bytes(w)


# --- init ---
conn, fm = new_sensor()
check_true('init_writes_defaults', conn.writes == [INIT])

# --- frequency(): datasheet example ---
conn.queue_read(status(0x2FCA))
check_true('frequency_100', fm.frequency() == 100.0)
# 101.1 MHz high side 32k: N = floor(4*101325000/32768 + 0.5) = 12369
conn.queue_read(status(12369))
check_true('frequency_101_1', abs(fm.frequency() - 101.1) < 1e-9)

# --- set_frequency() ---
conn, fm = new_sensor()
conn.queue_read(status(10709))
fm.set_frequency(87.5)   # N = floor(4*87725000/32768 + 0.5) = 10709
check_true('set_frequency_87_5', conn.writes[-1] == with_pll(INIT, 10709))
try:
    fm.set_frequency(110.0)
    check_true('set_frequency_range', False)
except ValueError:
    check_true('set_frequency_range', True)

# --- mute() ---
conn, fm = new_sensor()
fm.mute(True)
check_true('mute_true', conn.writes[-1] == bytes([0x2F | MUTE, 0xCA, 0x50, 0x1E, 0x00]))
fm.mute(False)
check_true('mute_false', conn.writes[-1] == INIT)

# --- seek() up, station found at 101.1 MHz ---
conn, fm = new_sensor()
conn.queue_read(status(12369))          # search result
conn.queue_read(status(12369))          # settle poll after the rewrite
result = fm.seek(up=True)
start = 12247                           # 100.1 MHz: floor(4*100325000/32768 + 0.5)
search_write = bytes([SM | MUTE | (start >> 8), start & 0xFF, SUD | 0x50, 0x1E, 0x00])
check_true('seek_search_write', conn.writes[1] == search_write)
INIT_UP = bytes([0x2F, 0xCA, SUD | 0x50, 0x1E, 0x00])   # SUD stays set after an upward seek
check_true('seek_clears_sm', conn.writes[2] == with_pll(INIT_UP, 12369))
check_true('seek_result', abs(result - 101.1) < 1e-9)

# --- seek() down ---
conn, fm = new_sensor()
conn.queue_read(status(12369))
conn.queue_read(status(12369))
fm.seek(up=False)
start = 12222                           # 99.9 MHz
check_true('seek_down_write', conn.writes[1] == bytes([SM | MUTE | (start >> 8), start & 0xFF, 0x50, 0x1E, 0x00]))

# --- seek() band limit -> None and re-tune to 100.0 ---
conn, fm = new_sensor()
conn.queue_read(status(13211, blf=True))  # stopped at 108 MHz
conn.queue_read(status(0x2FCA))
result = fm.seek(up=True)
check_true('seek_band_limit_none', result is None)
check_true('seek_band_limit_retunes', conn.writes[-1] == INIT_UP)

# --- seek() keeps the caller's mute state ---
conn, fm = new_sensor()
fm.mute(True)
conn.queue_read(status(12369))
conn.queue_read(status(12369))
fm.seek(up=True)
check_true('seek_keeps_mute', conn.writes[-1][0] & MUTE)

# --- configure(): 13 MHz clock re-tunes with fref = 50 kHz ---
conn, fm = new_sensor()
conn.queue_read(status(8018))
fm.configure(clock=TEA5767Full.CLOCK_13M)  # N = floor(4*100225000/50000 + 0.5) = 8018
check_true('configure_13m', conn.writes[-1] == bytes([8018 >> 8, 8018 & 0xFF, 0x50, 0x0E, 0x00]))
conn.queue_read(status(8018))
check_true('frequency_13m', fm.frequency() == 100.0)

# --- configure(): 6.5 MHz clock sets PLLREF ---
conn, fm = new_sensor()
conn.queue_read(status(8018))
fm.configure(clock=TEA5767Full.CLOCK_6M5)
check_true('configure_6m5', conn.writes[-1] == bytes([8018 >> 8, 8018 & 0xFF, 0x50, 0x0E, PLLREF]))

# --- configure(): low-side injection, Japan band, 75 us, SSL high ---
conn, fm = new_sensor()
conn.queue_read(status(12180))
fm.configure(band=TEA5767Full.BAND_JAPAN, high_side_injection=False,
             de_emphasis=TEA5767Full.DE_EMPHASIS_75US,
             search_stop_level=TEA5767Full.SSL_HIGH)
# N = floor(4*99775000/32768 + 0.5) = 12180
check_true('configure_low_side', conn.writes[-1] == bytes([12180 >> 8, 12180 & 0xFF, 0x60, 0x1E | BL, DTC]))
conn.queue_read(status(12180))
check_true('frequency_low_side', fm.frequency() == 100.0)
try:
    fm.configure(search_stop_level=0)
    check_true('configure_ssl_range', False)
except ValueError:
    check_true('configure_ssl_range', True)

# --- audio setters (chained) ---
conn, fm = new_sensor()
w = bytearray(INIT)
fm.set_mono(True)
w[2] |= MS
check_true('set_mono', conn.writes[-1] == bytes(w))
fm.set_channel_mute(True, False)
w[2] |= ML
check_true('set_channel_mute_left', conn.writes[-1] == bytes(w))
fm.set_channel_mute(False, True)
w[2] = (w[2] & ~ML) | MR
check_true('set_channel_mute_right', conn.writes[-1] == bytes(w))
fm.set_soft_mute(False)
w[3] &= ~SMUTE
check_true('set_soft_mute', conn.writes[-1] == bytes(w))
fm.set_high_cut_control(False)
w[3] &= ~HCC
check_true('set_high_cut_control', conn.writes[-1] == bytes(w))
fm.set_stereo_noise_cancel(False)
w[3] &= ~SNC
check_true('set_stereo_noise_cancel', conn.writes[-1] == bytes(w))

# --- ports and search indicator ---
conn, fm = new_sensor()
fm.set_port(1, True)
check_true('set_port_1', conn.writes[-1] == bytes([0x2F, 0xCA, 0x51, 0x1E, 0x00]))
fm.set_port(2, True)
check_true('set_port_2', conn.writes[-1] == bytes([0x2F, 0xCA, 0x51, 0x9E, 0x00]))
fm.set_search_indicator(True)
check_true('set_search_indicator', conn.writes[-1] == bytes([0x2F, 0xCA, 0x51, 0x9F, 0x00]))
try:
    fm.set_port(3, True)
    check_true('set_port_range', False)
except ValueError:
    check_true('set_port_range', True)

# --- standby ---
conn, fm = new_sensor()
fm.standby(True)
check_true('standby_on', conn.writes[-1] == bytes([0x2F, 0xCA, 0x50, 0x1E | STBY, 0x00]))
n_reads_before = len(conn._read_queue)
conn.queue_read(status(0x2FCA))
fm.standby(False)
check_true('standby_off', conn.writes[-1] == INIT)
check_true('standby_off_polls', len(conn._read_queue) == n_reads_before)

# --- status accessors ---
conn, fm = new_sensor()
conn.queue_read(status(0x2FCA, rf=True))
check_true('is_ready', fm.is_ready())
conn.queue_read(status(0x2FCA, rf=False))
check_true('is_ready_false', not fm.is_ready())
conn.queue_read(status(0x2FCA, blf=True))
check_true('band_limit_reached', fm.band_limit_reached())
conn.queue_read(status(0x2FCA, stereo=True))
check_true('is_stereo', fm.is_stereo())
conn.queue_read(status(0x2FCA, level=11))
check_true('signal_level', fm.signal_level() == 11)
conn.queue_read(status(0x2FCA, if_count=0x36))
check_true('if_counter', fm.if_counter() == 0x36)
conn.queue_read(status(12369, rf=True, blf=False, stereo=True, if_count=0x38, level=9))
s = fm.read_status()
check_true('read_status', abs(s['frequency_mhz'] - 101.1) < 1e-9 and s['ready'] and not s['band_limit']
           and s['stereo'] and s['signal_level'] == 9 and s['if_counter'] == 0x38)

print('===DONE: {} passed, {} failed==='.format(passed, failed))
sys.exit(0 if failed == 0 else 1)
