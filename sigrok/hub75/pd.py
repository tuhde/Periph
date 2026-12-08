import sigrokdecode as srd

ANN_COLUMN  = 0
ANN_LATCH   = 1
ANN_WINDOW  = 2
ANN_PIXELS  = 3
ANN_FRAME   = 4
ANN_WARNING = 5
ANN_TIMING  = 6

CH_CLK, CH_LAT, CH_OE = 0, 1, 2
# Optional channels, numbered after the three required ones.
CH_DATA = (3, 4, 5, 6, 7, 8)          # r1 g1 b1 r2 g2 b2
CH_ADDR = (9, 10, 11, 12, 13)         # a b c d e


class SamplerateError(Exception):
    pass


def _fmt_time(seconds):
    if seconds >= 1e-3:
        return '%.3f ms' % (seconds * 1e3)
    if seconds >= 1e-6:
        return '%.2f µs' % (seconds * 1e6)
    return '%.0f ns' % (seconds * 1e9)


class Decoder(srd.Decoder):
    api_version = 3
    id = 'hub75'
    name = 'HUB75'
    longname = 'HUB75 / HUB75E RGB LED matrix interface'
    desc = ('Decode HUB75 shift, latch, row address and output enable lines '
            'and reconstruct the displayed frame.')
    license = 'gplv2+'
    inputs = ['logic']
    outputs = ['hub75']
    tags = ['Display']

    channels = (
        {'id': 'clk', 'name': 'CLK', 'desc': 'Shift clock'},
        {'id': 'lat', 'name': 'LAT', 'desc': 'Latch (STB)'},
        {'id': 'oe',  'name': 'OE',  'desc': 'Output enable, active low'},
    )
    optional_channels = (
        {'id': 'r1', 'name': 'R1', 'desc': 'Red, upper half'},
        {'id': 'g1', 'name': 'G1', 'desc': 'Green, upper half'},
        {'id': 'b1', 'name': 'B1', 'desc': 'Blue, upper half'},
        {'id': 'r2', 'name': 'R2', 'desc': 'Red, lower half'},
        {'id': 'g2', 'name': 'G2', 'desc': 'Green, lower half'},
        {'id': 'b2', 'name': 'B2', 'desc': 'Blue, lower half'},
        {'id': 'a',  'name': 'A',  'desc': 'Row address bit 0'},
        {'id': 'b',  'name': 'B',  'desc': 'Row address bit 1'},
        {'id': 'c',  'name': 'C',  'desc': 'Row address bit 2'},
        {'id': 'd',  'name': 'D',  'desc': 'Row address bit 3'},
        {'id': 'e',  'name': 'E',  'desc': 'Row address bit 4'},
    )
    options = (
        {'id': 'clk_edge', 'desc': 'CLK edge that samples the data',
         'default': 'rising', 'values': ('rising', 'falling')},
        {'id': 'min_blanking_ns',
         'desc': 'Warn if OE is high for less than this between windows (ns, 0 = off)',
         'default': 0},
        {'id': 'show_columns', 'desc': 'Annotate every shifted column',
         'default': 'yes', 'values': ('yes', 'no')},
    )
    annotations = (
        ('column',  'Column'),
        ('latch',   'Latch'),
        ('window',  'OE window'),
        ('pixels',  'Pixel levels'),
        ('frame',   'Frame'),
        ('warning', 'Warning'),
        ('timing',  'Timing marker'),
    )
    annotation_rows = (
        ('columns',  'Columns',    (ANN_COLUMN,)),
        ('latches',  'Latches',    (ANN_LATCH,)),
        ('windows',  'OE windows', (ANN_WINDOW,)),
        ('pixels',   'Pixels',     (ANN_PIXELS,)),
        ('frames',   'Frames',     (ANN_FRAME,)),
        ('timing',   'Timing',     (ANN_TIMING,)),
        ('warnings', 'Warnings',   (ANN_WARNING,)),
    )

    def __init__(self):
        self.reset()

    def reset(self):
        self.samplerate = None
        self.columns = []          # columns shifted since the last latch
        self.latched = ()          # content of the output register
        self.column_count = None   # columns per latch seen before
        self.window = None         # (start sample, row) of the open OE window
        self.segment = None        # start sample of the open display segment
        self.window_end = None     # end sample of the previous OE window
        self.last_row = None
        self.frame = None          # accumulator, None until the first wrap
        self.frame_number = 0

    def start(self):
        self.out_ann = self.register(srd.OUTPUT_ANN)
        self.out_python = self.register(srd.OUTPUT_PYTHON)

    def metadata(self, key, value):
        if key == srd.SRD_CONF_SAMPLERATE:
            self.samplerate = value

    def _seconds(self, samples):
        return samples / self.samplerate

    def _warn(self, ss, es, message, tag):
        self.put(ss, es, self.out_ann, [ANN_WARNING, [message, tag]])

    def _mark(self, name, description, short):
        """Zero-width timing marker for the conformance checks."""
        self.put(self.samplenum, self.samplenum, self.out_ann, [ANN_TIMING, [
            '%s: %s' % (name, description), name, short,
        ]])

    def _row(self, pins):
        row = 0
        for bit, channel in enumerate(CH_ADDR):
            if self.has_channel(channel) and pins[channel]:
                row |= 1 << bit
        return row

    def _column_bits(self, pins):
        value = 0
        for bit, channel in enumerate(CH_DATA):
            if self.has_channel(channel) and pins[channel]:
                value |= 1 << bit
        return value

    # --- shift register and latch ---

    def _shift(self, pins):
        value = self._column_bits(pins)
        self.columns.append((self.samplenum, value))

    def _put_column(self, index, start, end, value):
        bits = ''.join('1' if value >> b & 1 else '0' for b in range(6))
        self.put(start, end, self.out_ann, [ANN_COLUMN, [
            'col %d: RGB1 %s RGB2 %s' % (index, bits[:3], bits[3:]),
            '%s %s' % (bits[:3], bits[3:]),
            '%02X' % value,
        ]])
        self.put(start, end, self.out_python, ('COLUMN', (index, value)))

    def _flush_columns(self, end):
        """Annotate the shifted columns; each lasts until the next clock."""
        if self.options['show_columns'] != 'yes' or not self.columns:
            return
        period = (self.columns[1][0] - self.columns[0][0]
                  if len(self.columns) > 1 else max(1, end - self.columns[0][0]))
        for index, (start, value) in enumerate(self.columns):
            if index + 1 < len(self.columns):
                stop = self.columns[index + 1][0]
            else:
                stop = min(end, start + period)
            self._put_column(index, start, max(stop, start + 1), value)

    def _latch(self, start):
        count = len(self.columns)
        self._flush_columns(start)
        self.put(start, self.samplenum, self.out_ann, [ANN_LATCH, [
            'LAT: %d columns' % count, 'LAT %d' % count, 'LAT',
        ]])
        self.put(start, self.samplenum, self.out_python, ('LATCH', count))
        if count:
            if self.column_count is not None and count != self.column_count:
                self._warn(start, self.samplenum,
                           'Column count changed from %d to %d' % (self.column_count, count),
                           'COLS?')
            self.column_count = count
            self.latched = tuple(value for _, value in self.columns)
        self.columns = []

    # --- display ---

    def _end_segment(self, row):
        """Account the lit time of the latched data on one row address."""
        if self.segment is None:
            return
        duration = self.samplenum - self.segment
        self.segment = self.samplenum
        if self.frame is None or duration <= 0:
            return
        entry = self.frame['rows'].setdefault(
            row, {'total': 0, 'data': {}, 'windows': [], 'ss': None, 'es': None})
        entry['total'] += duration
        entry['data'][self.latched] = entry['data'].get(self.latched, 0) + duration

    def _open_window(self, row):
        start = self.samplenum
        if self.window_end is not None:
            self._mark('blanking_end', 'outputs enabled again', 'B>')
            blanking = start - self.window_end
            if self.frame is not None:
                shortest = self.frame['blanking']
                self.frame['blanking'] = blanking if shortest is None else min(shortest, blanking)
            minimum = self.options['min_blanking_ns']
            if minimum and self._seconds(blanking) * 1e9 < minimum:
                self._warn(self.window_end, start,
                           'Blanking %s shorter than %d ns' %
                           (_fmt_time(self._seconds(blanking)), minimum), 'BLANK?')
        if self.last_row is not None and row != self.last_row:
            if row < self.last_row:
                if self.frame is not None:
                    self._mark('refresh_end', 'all row addresses scanned', 'R>')
                self._mark('refresh_start', 'first row address', '<R')
                self._end_frame(start)
                self.frame = {'start': start, 'rows': {}, 'blanking': None}
            elif row != self.last_row + 1:
                self._warn(start, start + 1,
                           'Row address jumped from %d to %d' % (self.last_row, row), 'ADDR?')
        self.last_row = row
        self.window = (start, row)
        self.segment = start

    def _close_window(self):
        start, row = self.window
        self._end_segment(row)
        self.window = None
        self.segment = None
        self.window_end = self.samplenum
        self._mark('blanking_start', 'outputs disabled', '<B')
        duration = self.samplenum - start
        seconds = self._seconds(duration)
        self.put(start, self.samplenum, self.out_ann, [ANN_WINDOW, [
            'row %d: OE low %s' % (row, _fmt_time(seconds)),
            'row %d %s' % (row, _fmt_time(seconds)),
            'r%d' % row,
        ]])
        self.put(start, self.samplenum, self.out_python, ('WINDOW', (row, seconds)))
        if self.frame is not None and row in self.frame['rows']:
            entry = self.frame['rows'][row]
            entry['windows'].append(duration)
            if entry['ss'] is None:
                entry['ss'] = start
            entry['es'] = self.samplenum

    # --- frame reconstruction ---

    def _levels(self, entry, shift):
        """Linear (r, g, b) level 0..1 per column for one data half of a row."""
        width = self.column_count or 0
        lit = [[0, 0, 0] for _ in range(width)]
        for data, duration in entry['data'].items():
            for x, value in enumerate(data[-width:] if width else ()):
                for c in range(3):
                    if value >> (shift + c) & 1:
                        lit[x][c] += duration
        total = entry['total']
        return [tuple(v / total for v in pixel) for pixel in lit]

    def _end_frame(self, end):
        frame = self.frame
        if frame is None or not frame['rows']:
            return
        start = frame['start']
        rows = frame['rows']
        scan = max(rows) + 1
        width = self.column_count or 0
        self.frame_number += 1
        refresh = self.samplerate / (end - start)
        blanking = (None if frame['blanking'] is None
                    else self._seconds(frame['blanking']))

        missing = [r for r in range(scan) if r not in rows]
        if missing:
            self._warn(start, end,
                       'Frame without row address %s' % ', '.join(str(r) for r in missing),
                       'ADDR?')

        has_data = any(self.has_channel(c) for c in CH_DATA)
        pixels = None
        if has_data and width:
            black = [(0.0, 0.0, 0.0)] * width
            upper = [black] * scan
            lower = [black] * scan
            for row, entry in sorted(rows.items()):
                upper[row] = self._levels(entry, 0)
                lower[row] = self._levels(entry, 3)
                text = [' '.join('%02X%02X%02X' % tuple(int(v * 255 + 0.5) for v in p)
                                 for p in half) for half in (upper[row], lower[row])]
                if entry['ss'] is not None:
                    self.put(entry['ss'], entry['es'], self.out_ann, [ANN_PIXELS, [
                        'y %d: %s / y %d: %s' % (row, text[0], row + scan, text[1]),
                        'y %d / %d levels' % (row, row + scan),
                        'y%d' % row,
                    ]])
            pixels = upper + lower

        # On-times of one row; with binary code modulation these show the plane weights.
        first = rows[min(rows)]
        on_times = [self._seconds(d) for d in first['windows']]
        lit = self._seconds(first['total'])
        blank_text = 'n/a' if blanking is None else _fmt_time(blanking)

        self.put(start, end, self.out_ann, [ANN_FRAME, [
            'frame %d: %d row addresses x %d columns, %.1f Hz, %d windows and %s lit per row, '
            'minimum blanking %s' %
            (self.frame_number, scan, width, refresh, len(on_times), _fmt_time(lit), blank_text),
            'frame %d: %dx%d %.1f Hz' % (self.frame_number, scan, width, refresh),
            'F%d' % self.frame_number,
        ]])
        self.put(start, end, self.out_python, ('FRAME', {
            'number': self.frame_number,
            'scan': scan,
            'columns': width,
            'refresh_hz': refresh,
            'on_times': on_times,
            'min_blanking': blanking,
            'pixels': pixels,
        }))

    def decode(self):
        if not self.samplerate:
            raise SamplerateError('HUB75 decoder requires a sample rate.')

        watched = [CH_CLK, CH_LAT, CH_OE]
        watched += [c for c in CH_ADDR if self.has_channel(c)]
        conditions = [{channel: 'e'} for channel in watched]
        sample_level = 1 if self.options['clk_edge'] == 'rising' else 0

        pins = self.wait({'skip': 0})
        clk, lat, oe = pins[CH_CLK], pins[CH_LAT], pins[CH_OE]
        row = self._row(pins)
        latch_start = None

        while True:
            pins = self.wait(conditions)
            new_clk, new_lat, new_oe = pins[CH_CLK], pins[CH_LAT], pins[CH_OE]
            new_row = self._row(pins)

            if new_clk != clk and new_clk == sample_level:
                self._shift(pins)

            if new_lat and not lat:
                latch_start = self.samplenum
                if not oe and not new_oe:
                    self._warn(self.samplenum, self.samplenum + 1,
                               'LAT while the outputs are enabled', 'LAT?')

            if new_row != row and not oe and not new_oe:
                self._warn(self.samplenum, self.samplenum + 1,
                           'Row address changed while the outputs are enabled', 'ADDR?')
                if self.window is not None:
                    self._end_segment(row)
                    self.window = (self.window[0], new_row)

            if lat and not new_lat:
                # The output register follows the shift register while LAT is
                # high, so its content is final at the falling edge.
                if self.window is not None:
                    self._end_segment(self.window[1])
                self._latch(self.samplenum if latch_start is None else latch_start)
                latch_start = None

            if oe and not new_oe:
                self._open_window(new_row)
            elif new_oe and not oe and self.window is not None:
                self._close_window()

            clk, lat, oe, row = new_clk, new_lat, new_oe, new_row
