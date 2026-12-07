"""HUB75 / HUB75E connection for MicroPython on RP2040 / RP2350 (PIO + DMA).

The same two PIO programs as the Pico SDK implementation: one shifts the
columns, the other drives the row address and OE. DMA channels restart each
other, so the refresh needs no CPU.
"""

import sys
from array import array

import micropython
import uctypes
from machine import Pin, freq

from .hub75_base import HUB75ConnectionBase, hub75_on_time

try:
    import rp2
except ImportError:  # not the RP2 port; the constructor reports it
    rp2 = None

# Row-machine cycles with OE high between two windows, without the delay loop.
_ROW_OVERHEAD = 13

if rp2:
    # The assembler provides the instruction names inside these functions.
    def _data_program():
        # Side-set bit 0 is CLK, bit 1 is LAT.
        wrap_target()                  # noqa: F821
        mov(x, y)           .side(0)   # noqa: F821
        label('column')                # noqa: F821
        out(pins, 6)        .side(0)   # noqa: F821
        jmp(x_dec, 'column').side(1)   # noqa: F821
        irq(4)              .side(0)   # noqa: F821
        wait(1, irq, 5)     .side(0)   # noqa: F821
        nop()               .side(2) [1]  # noqa: F821
        irq(6)              .side(0)   # noqa: F821
        wrap()                         # noqa: F821

    def _data_program_inverted():
        # The same with CLK inverted, for panels that sample on the falling edge.
        wrap_target()                  # noqa: F821
        mov(x, y)           .side(1)   # noqa: F821
        label('column')                # noqa: F821
        out(pins, 6)        .side(1)   # noqa: F821
        jmp(x_dec, 'column').side(0)   # noqa: F821
        irq(4)              .side(1)   # noqa: F821
        wait(1, irq, 5)     .side(1)   # noqa: F821
        nop()               .side(3) [1]  # noqa: F821
        irq(6)              .side(1)   # noqa: F821
        wrap()                         # noqa: F821

    def _row_program():
        # Side-set is OE (active low). Two words per slot: address bits 0-4 with
        # the on-time above, then the dark rest of the window, so brightness does
        # not change the slot length.
        wrap_target()                  # noqa: F821
        label('top')                   # noqa: F821
        pull(block)         .side(1)   # noqa: F821
        wait(1, irq, 4)     .side(1)   # noqa: F821
        out(pins, 5)        .side(1)   # noqa: F821
        nop()               .side(1)   # noqa: F821
        irq(5)              .side(1)   # noqa: F821
        wait(1, irq, 6)     .side(1)   # noqa: F821
        mov(x, y)           .side(1)   # noqa: F821
        label('blank')                 # noqa: F821
        jmp(x_dec, 'blank') .side(1)   # noqa: F821
        out(x, 27)          .side(1)   # noqa: F821
        jmp(not_x, 'rest')  .side(1)   # noqa: F821
        label('on')                    # noqa: F821
        jmp(x_dec, 'on')    .side(0)   # noqa: F821
        label('rest')                  # noqa: F821
        pull(block)         .side(1)   # noqa: F821
        out(x, 32)          .side(1)   # noqa: F821
        label('dark')                  # noqa: F821
        jmp(x_dec, 'dark')  .side(1)   # noqa: F821
        wrap()                         # noqa: F821


@micropython.viper
def _pack_viper(planes, rgb, tables, info):
    # info: columns, scan, depth, 16 rounding offsets, one table start per column
    out = ptr8(planes)                 # noqa: F821
    data = ptr8(rgb)                   # noqa: F821
    table = ptr16(tables)              # noqa: F821
    config = ptr32(info)               # noqa: F821
    columns = config[0]
    scan = config[1]
    depth = config[2]
    for row in range(scan):
        lower = row + scan
        for x in range(columns):
            base = config[19 + x]
            offset = config[3 + (row & 3) * 4 + (x & 3)]
            pixel = (row * columns + x) * 3
            r1 = (table[base + data[pixel]] + offset) >> 5
            g1 = (table[base + 256 + data[pixel + 1]] + offset) >> 5
            b1 = (table[base + 512 + data[pixel + 2]] + offset) >> 5
            offset = config[3 + (lower & 3) * 4 + (x & 3)]
            pixel = (lower * columns + x) * 3
            r2 = (table[base + data[pixel]] + offset) >> 5
            g2 = (table[base + 256 + data[pixel + 1]] + offset) >> 5
            b2 = (table[base + 512 + data[pixel + 2]] + offset) >> 5
            index = row * depth * columns + x
            for p in range(depth):
                out[index] = (((r1 >> p) & 1) | (((g1 >> p) & 1) << 1) | (((b1 >> p) & 1) << 2)
                              | (((r2 >> p) & 1) << 3) | (((g2 >> p) & 1) << 4)
                              | (((b2 >> p) & 1) << 5))
                index += columns


@micropython.viper
def _zero_viper(buffer, length: int):
    out = ptr8(buffer)                 # noqa: F821
    for i in range(length):
        out[i] = 0


class HUB75Connection(HUB75ConnectionBase):
    """HUB75 connection for MicroPython on the RP2 port.

    Pins are GPIO numbers. R1 G1 B1 R2 G2 B2 must be consecutive, LAT must be
    CLK + 1 and the address lines consecutive from A. Uses two state machines
    of one PIO block and four DMA channels.

    Args:
        pins: HUB75Pins with GPIO numbers.
        clock_hz: Shift clock the wiring supports, up to 25 MHz.
        en_pin: Optional OutputPin enabling the level shifter or panel supply.
        en_active_high: True if the EN pin is active-high.
        sm_id: First of the two state machines (0, 2, 4, 6, ...); MicroPython
            cannot tell whether another program uses them.

    Raises:
        NotImplementedError: On other MicroPython ports.
    """

    def __init__(self, pins, clock_hz=10000000, en_pin=None, en_active_high=True, sm_id=0):
        if sys.platform != 'rp2' or rp2 is None:
            raise NotImplementedError('HUB75 needs the MicroPython RP2 port')
        super().__init__(pins, clock_hz, en_pin, en_active_high)
        self._sm_id = sm_id
        self._blanked = False
        self._dma = []
        self._data_sm = None
        self._row_sm = None
        self._programs = ()
        Pin(pins.oe, Pin.OUT, value=1)

    # --- engine hooks -------------------------------------------------------

    def _check_pins(self):
        super()._check_pins()
        pins = self.pins
        data = pins.data()
        if any(pin != data[0] + i for i, pin in enumerate(data)):
            raise ValueError('R1 G1 B1 R2 G2 B2 must be consecutive GPIOs')
        if pins.lat != pins.clk + 1:
            raise ValueError('LAT must be CLK + 1')
        if any(pin != pins.a + i for i, pin in enumerate(pins.address(self.address_bits))):
            raise ValueError('address lines must be consecutive from A')
        if self._sm_id % 4 > 2:
            raise ValueError('both state machines must be in one PIO block')

    def _configure_colour(self, corrections):
        super()._configure_colour(corrections)
        self._info = array('i', (self.columns, self.scan, self.bit_depth))
        self._info.extend(self._bias)
        self._info.extend(self._column_table)

    def _engine_clock(self, requested):
        # Two PIO cycles per column, 16.8 fractional divider, never faster than requested.
        system = freq()
        divider = (system * 256 + 2 * requested - 1) // (2 * requested)
        divider = min(max(divider, 256), 0xFFFF00)
        self._pio_hz = system * 256 // divider
        return self._pio_hz // 2

    def _gpio_write(self, pin, high):
        Pin(pin, Pin.OUT, value=1 if high else 0)

    def _engine_start(self):
        slots = self.scan * self.bit_depth
        self._data = [bytearray(slots * self.columns) for _ in range(2)]
        self._rows = [array('I', bytearray(slots * 8)) for _ in range(2)]
        self._front = 0
        self._row_front = 0
        self._fill_rows(self._rows[0])
        self._data_next = array('I', (uctypes.addressof(self._data[0]),))
        self._row_next = array('I', (uctypes.addressof(self._rows[0]),))
        try:
            self._start_machines()
            self._start_dma(slots)
        except Exception:
            self._release()
            raise

    def _engine_stop(self):
        self._release()
        pins = self.pins
        Pin(pins.oe, Pin.OUT, value=1)
        for pin in pins.data() + pins.address(self.address_bits) + (pins.clk, pins.lat):
            Pin(pin, Pin.OUT, value=0)

    def _engine_wait_swap(self):
        self._wait_for(self._dma[0], self._data[self._front], len(self._data[self._front]))

    def _engine_submit(self, rgb):
        back = self._front ^ 1
        buffer = self._data[back]
        if rgb is None:
            _zero_viper(buffer, len(buffer))
        else:
            _pack_viper(buffer, rgb, self._tables, self._info)
        self._data_next[0] = uctypes.addressof(buffer)
        self._front = back

    def _engine_brightness(self):
        self._swap_rows()

    def _engine_blank(self, blank):
        self._blanked = blank
        self._swap_rows()
        self._wait_for(self._dma[2], self._rows[self._row_front], len(self._rows[0]) * 4)

    # --- internals ----------------------------------------------------------

    def _fill_rows(self, words):
        brightness = 0 if self._blanked else self.brightness
        index = 0
        for row in range(self.scan):
            for p in range(self.bit_depth):
                window = self.timing.base << p
                on = hub75_on_time(window, brightness)
                words[index] = row | ((2 * on - 1 if on else 0) << 5)
                words[index + 1] = 2 * (window - on)
                index += 2

    def _swap_rows(self):
        self._wait_for(self._dma[2], self._rows[self._row_front], len(self._rows[0]) * 4)
        back = self._row_front ^ 1
        self._fill_rows(self._rows[back])
        self._row_next[0] = uctypes.addressof(self._rows[back])
        self._row_front = back

    @staticmethod
    def _wait_for(channel, buffer, length):
        # Until the channel reads from the buffer submitted last.
        start = uctypes.addressof(buffer)
        while not 0 <= channel.registers[0] - start < length:
            pass

    def _start_machines(self):
        pins = self.pins
        bits = self.address_bits
        program = _data_program_inverted if self.invert_clk else _data_program
        clk_idle = rp2.PIO.OUT_HIGH if self.invert_clk else rp2.PIO.OUT_LOW
        data_program = rp2.asm_pio(
            out_init=(rp2.PIO.OUT_LOW,) * 6,
            sideset_init=(clk_idle, rp2.PIO.OUT_LOW),
            out_shiftdir=rp2.PIO.SHIFT_RIGHT, autopull=True, pull_thresh=6)(program)
        row_program = rp2.asm_pio(
            out_init=(rp2.PIO.OUT_LOW,) * bits,
            sideset_init=rp2.PIO.OUT_HIGH,
            out_shiftdir=rp2.PIO.SHIFT_RIGHT)(_row_program)

        self._data_sm = rp2.StateMachine(self._sm_id, data_program, freq=self._pio_hz,
                                         out_base=Pin(pins.r1), sideset_base=Pin(pins.clk))
        self._programs = (data_program,)
        self._row_sm = rp2.StateMachine(self._sm_id + 1, row_program, freq=self._pio_hz,
                                        out_base=Pin(pins.a), sideset_base=Pin(pins.oe))
        self._programs = (data_program, row_program)

        blank = 2 * self.timing.blanking
        self._load_y(self._data_sm, self.columns - 1)
        self._load_y(self._row_sm, blank - _ROW_OVERHEAD if blank > _ROW_OVERHEAD else 0)

    @staticmethod
    def _load_y(machine, value):
        machine.put(value)
        machine.exec('pull()')
        machine.exec('mov(y, osr)')
        machine.exec('out(null, 32)')  # mark the output shift register empty again

    def _start_dma(self, slots):
        self._dma = []
        for _ in range(4):
            self._dma.append(rp2.DMA())
        data, data_control, row, row_control = self._dma
        self._chain(data, data_control, self._sm_id, self._data_sm, self._data_next,
                    slots * self.columns, 0)
        self._chain(row, row_control, self._sm_id + 1, self._row_sm, self._row_next, 2 * slots,
                    2)
        data_control.active(1)
        row_control.active(1)
        self._data_sm.active(1)
        self._row_sm.active(1)

    @staticmethod
    def _chain(channel, control, sm_id, machine, next_address, count, size):
        dreq = (sm_id // 4) * 8 + sm_id % 4
        channel.config(write=machine, count=count, ctrl=channel.pack_ctrl(
            size=size, inc_read=True, inc_write=False, treq_sel=dreq, chain_to=control.channel))
        # Word 15 of the channel registers is READ_ADDR with trigger.
        control.config(read=next_address, write=uctypes.addressof(channel.registers) + 15 * 4,
                       count=1, ctrl=control.pack_ctrl(
                           size=2, inc_read=False, inc_write=False, chain_to=control.channel))

    def _release(self):
        # Disable all channels first so that none restarts another (word 4: CTRL, no trigger).
        for channel in self._dma:
            channel.registers[4] = 0
        for channel in self._dma:
            channel.active(0)
            channel.close()
        self._dma = []
        for machine in (self._data_sm, self._row_sm):
            if machine:
                machine.active(0)
        block = rp2.PIO(self._sm_id // 4)
        for program in self._programs:
            block.remove_program(program)
        self._programs = ()
        self._data_sm = None
        self._row_sm = None
        self._data = None
        self._rows = None
