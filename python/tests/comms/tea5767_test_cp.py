import time
import busio
import _testconfig as cfg
from periph.connection.i2c_circuitpython import I2CConnection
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


i2c = busio.I2C(cfg.SCL, cfg.SDA, frequency=cfg.FREQ)
connection = I2CConnection(i2c, cfg.ADDR)
fm = TEA5767Full(connection, frequency_mhz=100.0)

check_true('is_ready after init', fm.is_ready())
check_true('frequency near 100.0 MHz', abs(fm.frequency() - 100.0) < 0.06)

fm.set_frequency(97.5)
check_true('set_frequency: frequency near 97.5 MHz', abs(fm.frequency() - 97.5) < 0.06)

s = fm.read_status()
check_true('signal_level in range', 0 <= s['signal_level'] <= 15)
check_true('if_counter in range', 0 <= s['if_counter'] <= 127)

fm.mute(True)
fm.mute(False)
check_true('mute/unmute keeps frequency', abs(fm.frequency() - 97.5) < 0.06)

freq = fm.seek(up=True)
check_true('seek: result is float or None', freq is None or isinstance(freq, float))
if freq is not None:
    check_true('seek: frequency matches chip', abs(fm.frequency() - freq) < 0.06)

fm.configure(clock=TEA5767Full.CLOCK_32K, high_side_injection=False)
fm.set_frequency(100.0)
check_true('low-side injection: frequency near 100.0 MHz', abs(fm.frequency() - 100.0) < 0.06)
fm.configure(high_side_injection=True)

fm.standby(True)
time.sleep(0.01)
fm.standby(False)
check_true('after standby cycle: is_ready', fm.is_ready())

print('===DONE: {} passed, {} failed==='.format(passed, failed))

i2c.deinit()
