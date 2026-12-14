from .charlcd_base import CharLcdConnection


class CharLcdConnectionMock(CharLcdConnection):
    """In-memory CharLcdConnection for unit tests — no hardware, no bus.

    `events` records every call in order: ('reset',), ('write', rs, value),
    ('backlight', on), ('delay_us', us), ('delay_ms', ms). Delays return at once.

    Args:
        interface_bits: Reported interface width, 4 (default) or 8.
        has_backlight: Reported backlight capability.
    """

    def __init__(self, interface_bits=4, has_backlight=True):
        self.interface_bits = interface_bits
        self.has_backlight = has_backlight
        self.backlight = False
        self.events = []

    @property
    def writes(self):
        """list: (rs, value) of every write() so far."""
        return [(e[1], e[2]) for e in self.events if e[0] == 'write']

    def clear_log(self):
        """Forget all recorded events."""
        self.events = []

    def write(self, value, rs):
        self.events.append(('write', bool(rs), value))

    def reset_interface(self):
        self.events.append(('reset',))

    def set_backlight(self, on):
        self.backlight = bool(on)
        self.events.append(('backlight', bool(on)))

    def delay_us(self, us):
        self.events.append(('delay_us', us))

    def delay_ms(self, ms):
        self.events.append(('delay_ms', ms))
