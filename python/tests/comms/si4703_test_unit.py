import struct
import sys

from periph.chips.comms.si4703 import Si4703Full, Si4703Minimal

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


class SimChip:
    """Register-pointer-less Si4703 simulator: writes start at 0x02, reads at 0x0A."""

    def __init__(self, dev=9, deviceid=0x1242):
        self.r = [0] * 16
        self.r[0] = deviceid
        self.r[1] = (dev << 6)
        self.r[7] = 0x0100
        self.writes = []
        self.rst = []
        self.base = 87500
        self.chan_ready = 0
        self.rds = None
        self.seek_target = 0x0A0

    def write(self, data):
        data = bytes(data)
        self.writes.append(data)
        for i in range(len(data) // 2):
            idx = 2 + i
            old = self.r[idx]
            self.r[idx] = struct.unpack('>H', data[2 * i:2 * i + 2])[0]
            if idx == 3:
                if self.r[3] & 0x8000 and not old & 0x8000:
                    self.r[11] = self.r[3] & 0x3FF
                    self.r[10] |= 0x4000
                elif not self.r[3] & 0x8000:
                    self.r[10] &= ~0x4000
            if idx == 2:
                if self.r[2] & 0x0100 and not old & 0x0100:
                    self.r[11] = self.seek_target
                    self.r[10] |= 0x4000
                    if self.seek_target == 0xFFFF:
                        self.r[10] |= 0x2000
                elif not self.r[2] & 0x0100:
                    self.r[10] &= ~(0x4000 | 0x2000)

    def read(self, n):
        out = b''
        idx = 0x0A
        for _ in range(n // 2):
            out += struct.pack('>H', self.r[idx])
            idx = (idx + 1) & 0x0F
        return out


def chip(cls=Si4703Full, dev=9, **kw):
    sim = SimChip(dev)
    return sim, cls(sim, **kw)


def words(data):
    return struct.unpack('>{}H'.format(len(data) // 2), data)


# --- init
sim, fm = chip(frequency_mhz=100.0, volume=8)
check_true('init: enabled and unmuted', sim.r[2] & 0x4001 == 0x4001)
check_true('init: SKMODE set', sim.r[2] & 0x0400)
check_true('init: de-emphasis 50us', sim.r[4] & 0x0800)
check_true('init: seek threshold 0x19 spacing 100k volume 8', sim.r[5] == (0x19 << 8) | 0x10 | 8)
check_true('init: SKSNR 4 SKCNT 8', sim.r[6] == 0x48)
check_true('init: channel 125 for 100.0 MHz', sim.r[3] & 0x3FF == 125)
check_true('init: TUNE cleared', not sim.r[3] & 0x8000)
check_true('init: never writes 0x07', all(len(w) <= 10 for w in sim.writes))
check_true('init: no 0x07 write w/o crystal', sim.r[7] == 0x0100)
check_true('part_info Si4703', fm.part_info()[0] == 9 and fm.has_rds())
sim2, fm2 = chip(dev=1)
check_true('part_info Si4702', fm2.part_info()[0] == 1 and not fm2.has_rds())
try:
    fm2.enable_rds(True)
    check_true('Si4702 enable_rds raises', False)
except NotImplementedError:
    check_true('Si4702 enable_rds raises', True)

# --- chip not found
try:
    Si4703Minimal(SimChip(deviceid=0x1234))
    check_true('wrong DEVICEID raises', False)
except OSError:
    check_true('wrong DEVICEID raises', True)

# --- crystal
sim, fm = chip(crystal_oscillator=True)
check_true('crystal: XOSCEN written', sim.r[7] == 0x8100)
check_true('crystal: 6-word write first', len(sim.writes[0]) == 12)
try:
    fm.set_gpio(3, 1)
    check_true('crystal: gpio3 value error', False)
except ValueError:
    check_true('crystal: gpio3 value error', True)

# --- frequency, volume, mute
sim, fm = chip()
fm.set_frequency(97.5)
check_true('set_frequency: chan 100', sim.r[3] & 0x3FF == 100)
check_true('frequency() reads back', abs(fm.frequency() - 97.5) < 1e-9)
try:
    fm.set_frequency(80.0)
    check_true('out-of-band raises', False)
except ValueError:
    check_true('out-of-band raises', True)
fm.set_volume(15)
check_true('set_volume', sim.r[5] & 0xF == 15)
try:
    fm.set_volume(16)
    check_true('volume range', False)
except ValueError:
    check_true('volume range', True)
fm.mute(True)
check_true('mute clears DMUTE', not sim.r[2] & 0x4000)
fm.mute(False)
check_true('unmute sets DMUTE', sim.r[2] & 0x4000)

# --- seek
sim.seek_target = 0x0A0
res = fm.seek(up=True)
check_true('seek up: frequency', abs(res - 103.5) < 1e-9)
check_true('seek: SEEK cleared', not sim.r[2] & 0x0100)
check_true('seek up bit', sim.r[2] & 0x0200)
sim.seek_target = 0xFFFF & 0x3FF
fm.seek(up=False)
check_true('seek down bit', not sim.r[2] & 0x0200)
sim.seek_target = 0xFFFF
sim.r[11] = 0
check_true('seek: SF/BL gives None', fm.seek() is None)

# --- configure
sim, fm = chip()
fm.configure(band=Si4703Full.BAND_JAPAN, space=Si4703Full.SPACE_50K, de_emphasis_us=75, seek_wrap=True)
check_true('configure: band bits', (sim.r[5] >> 6) & 3 == 2)
check_true('configure: space bits', (sim.r[5] >> 4) & 3 == 2)
check_true('configure: 75us', not sim.r[4] & 0x0800)
check_true('configure: wrap clears SKMODE', not sim.r[2] & 0x0400)
check_true('configure: retuned inside band', abs(fm.frequency() - 90.0) < 1e-9)
try:
    fm.configure(band=3)
    check_true('configure invalid', False)
except ValueError:
    check_true('configure invalid', True)

fm.configure_seek(threshold=30, snr=5, impulse=10)
check_true('configure_seek', sim.r[5] >> 8 == 30 and sim.r[6] & 0xFF == 0x5A)
fm.set_mono(True)
check_true('set_mono', sim.r[2] & 0x2000)
fm.set_softmute(False, rate=2, attenuation=3)
check_true('set_softmute', sim.r[2] & 0x8000 and sim.r[6] >> 12 == 0xB)
fm.set_extended_volume_range(True)
check_true('set_extended_volume_range', sim.r[6] & 0x100)
fm.set_stereo_blend(2)
check_true('set_stereo_blend', (sim.r[4] >> 6) & 3 == 2)
fm.set_agc(False)
check_true('set_agc off sets AGCD', sim.r[4] & 0x0400)
fm.set_gpio(1, Si4703Full.GPIO_HIGH)
fm.set_gpio(2, Si4703Full.GPIO_FUNCTION)
fm.set_gpio(3, Si4703Full.GPIO_LOW)
check_true('set_gpio fields', sim.r[4] & 0x3F == 0b100111)
try:
    fm.set_gpio(1, Si4703Full.GPIO_FUNCTION)
    check_true('gpio1 function value error', False)
except ValueError:
    check_true('gpio1 function value error', True)

# --- status
sim.r[10] = 0x1000 | 0x0100 | 50
check_true('signal_strength', fm.signal_strength() == 50)
check_true('is_stereo', fm.is_stereo())
check_true('is_station false when AFCRL', not fm.is_station())
sim.r[10] = 0x0100 | 50
check_true('is_station true', fm.is_station())
sim.r[10] = 0x0100 | 10
check_true('is_station false below threshold', not fm.is_station())

# --- RDS
fm.enable_rds(True)
check_true('enable_rds: RDS and RDSM', sim.r[4] & 0x1000 and sim.r[2] & 0x0800)
sim.r[10] = 0x8000 | 0x0800
check_true('rds_ready', fm.rds_ready())
check_true('rds_synchronized', fm.rds_synchronized())
sim.r[12:16] = [0x1111, 0x2222, 0x3333, 0x4444]
check_true('read_rds_group', fm.read_rds_group() == (0x1111, 0x2222, 0x3333, 0x4444))
sim.r[11] = 3 << 14
check_true('read_rds_group rejects uncorrectable', fm.read_rds_group() is None)
sim.r[11] = 1 << 14
check_true('read_rds_group accepts level 1', fm.read_rds_group(max_errors=1) is not None)
check_true('read_rds_group rejects level 1 at max 0', fm.read_rds_group(max_errors=0) is None)
sim.r[10] = 0
check_true('read_rds_group none when not ready', fm.read_rds_group() is None)

# --- standby
sim, fm = chip()
fm.mute(True)
fm.enable_rds(True)
fm.standby(True, audio_high_impedance=True)
check_true('standby: RDS cleared', not sim.r[4] & 0x1000)
check_true('standby: AHIZEN set', sim.r[7] & 0x4000)
check_true('standby: ENABLE and DISABLE cleared in shadow', not (fm._regs[0] & 0x41))
try:
    fm.set_frequency(100.0)
    check_true('standby: set_frequency errors', False)
except RuntimeError:
    check_true('standby: set_frequency errors', True)
sim.r[2] = 0
fm.standby(False)
check_true('wake: AHIZEN cleared', not sim.r[7] & 0x4000)
check_true('wake: enabled and still muted', sim.r[2] & 0x4001 == 0x0001)
check_true('wake: RDS restored', sim.r[4] & 0x1000)
check_true('wake: retuned', sim.r[3] & 0x3FF == 125)

# --- interrupt
sim, fm = chip()
fm.enable_interrupt(Si4703Full.SOURCE_SEEK_TUNE_COMPLETE | Si4703Full.SOURCE_RDS_READY)
check_true('enable_interrupt bits', sim.r[4] & 0xC000 == 0xC000 and (sim.r[4] >> 2) & 3 == 1)
fm.disable_interrupt(Si4703Full.SOURCE_RDS_READY)
check_true('disable one keeps GPIO2', sim.r[4] & 0x4000 and (sim.r[4] >> 2) & 3 == 1)
fm.disable_interrupt(Si4703Full.SOURCE_SEEK_TUNE_COMPLETE)
check_true('disable all frees GPIO2', (sim.r[4] >> 2) & 3 == 0)
sim.r[10] = 0x8000 | 0x4000
check_true('poll_interrupt', fm.poll_interrupt() == 3)


class FakePin:
    def __init__(self):
        self.handler = None
        self.trigger = None

    def on_edge(self, handler, trigger):
        self.handler = handler
        self.trigger = trigger

    def off_edge(self, handler):
        self.handler = None


sim.int_pin = FakePin()
got = []
fm.on_interrupt(got.append)
check_true('on_interrupt: falling edge', sim.int_pin.trigger == 2)
sim.int_pin.handler()
check_true('on_interrupt: callback', got == [3])
fm.off_interrupt()
check_true('off_interrupt', sim.int_pin.handler is None)


# --- reset_2wire
class Pin:
    def __init__(self, log, name):
        self.log = log
        self.name = name

    def set(self, high):
        self.log.append((self.name, high))


log = []
Si4703Minimal.reset_2wire(Pin(log, 'rst'), Pin(log, 'sdio'))
check_true('reset_2wire sequence', log == [('sdio', False), ('rst', False), ('rst', True)])

# --- minimal class hides Full API
sim, mini = chip(Si4703Minimal)
check_true('Minimal has no Full API', not hasattr(mini, 'configure'))

print('===DONE: {} passed, {} failed==='.format(passed, failed))
sys.exit(0 if failed == 0 else 1)
