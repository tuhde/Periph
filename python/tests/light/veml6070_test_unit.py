import sys

from periph.connection.i2c_mock import I2CConnectionMock
from periph.chips.light.veml6070 import VEML6070Full, VEML6070Minimal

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


def near(a, b, tol=1e-6):
    return abs(a - b) < tol


def raises(fn, exc):
    try:
        fn()
    except exc:
        return True
    return False


def cmds(c):
    return [w[0] for w in c.writes]


def make(ara=True):
    lsb, msb = I2CConnectionMock(), I2CConnectionMock()
    a = I2CConnectionMock() if ara else None
    return lsb, msb, a


# constructor: no bus access; Minimal init writes 0x06
lsb, msb, _ = make(False)
m = VEML6070Minimal(lsb, msb)
check_true('ctor_no_bus_access', lsb.writes == [] and msb.writes == [])
m.init()
check_true('init_command', cmds(lsb) == [0x06])
check_true('init_no_msb_write', msb.writes == [])

# read_uva: MSB from 0x39, LSB from 0x38
lsb.queue_read([0x34])
msb.queue_read([0x12])
check_true('read_uva_value', m.read_uva() == 0x1234)
lsb.queue_read([0xFF])
msb.queue_read([0xFF])
check_true('read_uva_max', m.read_uva() == 0xFFFF)

order = []


class Logged(I2CConnectionMock):
    def __init__(self, name):
        super().__init__()
        self.name = name

    def read(self, n):
        order.append(self.name)
        return super().read(n)


m2 = VEML6070Minimal(Logged('lsb'), Logged('msb'))
m2.read_uva()
check_true('read_order_msb_first', order == ['msb', 'lsb'])

# Full init: ARA read first, then 0x06; ARA NACK is ignored
lsb, msb, ara = make()
s = VEML6070Full(lsb, msb, ara)
check_true('full_ctor_no_bus_access', lsb.writes == [] and ara.writes == [])
ara.fail_next_reads(1)
s.init()
check_true('full_init_command', cmds(lsb) == [0x06])
check_true('full_init_ara_nack_ignored', s.command() == 0x06)

# integration time
expected = {0.5: 0x02, 1: 0x06, 2: 0x0A, 4: 0x0E}
for factor, cmd in expected.items():
    s.set_integration_time(factor)
    check_true('it_%s_command' % factor, cmds(lsb)[-1] == cmd)
    check_true('it_%s_get' % factor, s.get_integration_time() == factor)
check_true('it_invalid', raises(lambda: s.set_integration_time(3), ValueError))
check_true('it_invalid_no_write', cmds(lsb)[-1] == 0x0E)
s.set_integration_time(1)

# refresh time and irradiance
check_true('refresh_300k_1t', near(s.refresh_time(300), 0.125))
check_true('refresh_240k_1t', near(s.refresh_time(240), 0.100))
s.set_integration_time(4)
check_true('refresh_600k_4t', near(s.refresh_time(600), 1.0))
s.set_integration_time(1)
check_true('refresh_invalid', raises(lambda: s.refresh_time(0), ValueError))
lsb.queue_read([100])
msb.queue_read([0])
check_true('irradiance_240k', near(s.read_irradiance(240), 5.0))
lsb.queue_read([100])
msb.queue_read([0])
check_true('irradiance_300k', near(s.read_irradiance(300), 4.0))
lsb.queue_read([100])
msb.queue_read([0])
check_true('irradiance_default_rset', near(s.read_irradiance(), 4.0))

# shutdown / wake keep the other bits
s.set_integration_time(2)
s.shutdown()
check_true('shutdown_command', cmds(lsb)[-1] == 0x0B)
s.wake()
check_true('wake_command', cmds(lsb)[-1] == 0x0A)
s.set_integration_time(1)

# ACK
s.set_ack(True)
check_true('ack_102', s.command() == 0x26)
s.set_ack(True, 145)
check_true('ack_145', s.command() == 0x36)
s.set_ack(False, 145)
check_true('ack_off_145', s.command() == 0x16)
s.set_ack(False)
check_true('ack_off', s.command() == 0x06)
check_true('ack_invalid', raises(lambda: s.set_ack(True, 100), ValueError))
check_true('ack_invalid_no_change', s.command() == 0x06)

# interrupt enable / disable
s.enable_interrupt()
check_true('enable_interrupt_102', cmds(lsb)[-1] == 0x26)
s.enable_interrupt(145)
check_true('enable_interrupt_145', cmds(lsb)[-1] == 0x36)
s.disable_interrupt()
check_true('disable_interrupt_keeps_thd', cmds(lsb)[-1] == 0x16)
check_true('enable_interrupt_invalid', raises(lambda: s.enable_interrupt(50), ValueError))

# poll_interrupt: ARA ACK -> 1, NACK -> 0
ara.queue_read([0x71])
check_true('poll_interrupt_ack', s.poll_interrupt() == 1)
ara.fail_next_reads(1)
check_true('poll_interrupt_nack', s.poll_interrupt() == 0)
check_true('poll_no_writes_to_ara', ara.writes == [])
check_true('no_writes_to_msb', msb.writes == [])

# no ARA connection
lsb2, msb2, _ = make(False)
s2 = VEML6070Full(lsb2, msb2)
s2.init()
check_true('full_init_without_ara', cmds(lsb2) == [0x06])
check_true('poll_without_ara', raises(s2.poll_interrupt, NotImplementedError))


# interrupt subscription through an INT pin
class FakePin:
    def __init__(self):
        self.handler = None

    def on_edge(self, handler, trigger):
        self.handler = handler

    def off_edge(self, handler):
        if self.handler == handler:
            self.handler = None


pin = FakePin()
got = []
s.on_interrupt(got.append, int_pin=pin)
ara.queue_read([0x71])
pin.handler()
check_true('callback_on_ack', got == [1])
ara.fail_next_reads(1)
pin.handler()
check_true('no_callback_on_nack', got == [1])
s.off_interrupt()
check_true('off_interrupt_detaches', pin.handler is None)

pin2 = FakePin()
got2 = []
s2.on_interrupt(got2.append, int_pin=pin2)
pin2.handler()
check_true('callback_without_ara', got2 == [1])
s2.off_interrupt()

# reserved bits: bit 1 always set, bits 7:6 always clear
check_true('reserved_bits', all(c & 0xC2 == 0x02 for c in cmds(lsb)))

print('===DONE: %d passed, %d failed===' % (passed, failed))
sys.exit(1 if failed else 0)
