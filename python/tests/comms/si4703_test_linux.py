import os
import sys
import time

from periph.connection.i2c_linux import I2CConnection
from periph.chips.comms.si4703 import Si4703Full

I2C_BUS  = int(os.environ.get('LINUX_I2C_BUS', '1'))
I2C_ADDR = int(os.environ.get('I2C_ADDR', '0x10'), 16)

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


# The chip must already have been reset into 2-wire mode (see the spec, "Bus mode selection").
connection = I2CConnection(I2C_BUS, I2C_ADDR)
fm = Si4703Full(connection, frequency_mhz=100.0, volume=8)

check_true('part_info device is Si4702 or Si4703', fm.part_info()[0] in (1, 9))
check_true('frequency near 100.0 MHz', abs(fm.frequency() - 100.0) < 0.2)

fm.set_frequency(97.5)
check_true('set_frequency: frequency near 97.5 MHz', abs(fm.frequency() - 97.5) < 0.2)

fm.set_volume(10)
check_true('signal_strength in range', 0 <= fm.signal_strength() <= 75)
check_true('is_stereo is bool', fm.is_stereo() in (True, False))

fm.mute(True)
fm.mute(False)

freq = fm.seek(up=True)
check_true('seek: result is float or None', freq is None or isinstance(freq, float))

fm.set_mono(True)
fm.set_mono(False)
fm.configure_seek(threshold=25, snr=4, impulse=8)
check_true('poll_interrupt is int', isinstance(fm.poll_interrupt(), int))

fm.standby(True)
fm.standby(False)
check_true('standby/wake: frequency still valid', 87.4 < fm.frequency() < 108.1)

print('===DONE: {} passed, {} failed==='.format(passed, failed))
sys.exit(0 if failed == 0 else 1)
