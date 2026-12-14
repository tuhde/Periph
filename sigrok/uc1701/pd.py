import sigrokdecode as srd

from st7565.pd import Decoder as St7565Decoder, cmd_info

# Regulation ratio of the codes 0..7 (datasheet tables).
RATIOS = {
    'uc1701': (3.769, 4.396, 5.020, 5.643, 6.266, 6.891, 7.517, 8.143),
    'nt7534': (3.0, 3.5, 4.0, 4.5, 5.0, 5.5, 6.0, 6.4),
}


class Decoder(St7565Decoder):
    api_version = 3
    id = 'uc1701'
    name = 'UC1701'
    longname = 'UltraChip UC1701x / Novatek NT7534 LCD controller-driver (4-wire SPI)'
    desc = ('Decode the commands and display data of a UC1701x or NT7534 monochrome LCD controller on SPI: stacked '
            'on display_spi (with CD on its D/C# channel), or on spi to list the raw bytes.')
    license = 'gplv2+'
    inputs = ['display_spi', 'spi']
    outputs = ['uc1701']
    tags = ['Display', 'IC']
    options = (
        {'id': 'chip', 'desc': 'Controller', 'default': 'uc1701', 'values': ('uc1701', 'nt7534')},
    )

    def _cmd_info(self, code):
        chip = self.options['chip']
        if code == 0xFA:
            return (1, 'Set temperature compensation') if chip == 'uc1701' else None
        if code in (0x84, 0x85) and chip != 'nt7534':
            return None
        if code in (0xF8, 0xFE, 0xFF):
            return None
        return cmd_info(code)

    def _decode_cmd(self, n, args):
        if 0x20 <= n <= 0x27:
            return 'Set regulation ratio %.3g (code %d)' % (RATIOS[self.options['chip']][n & 7], n & 7)
        if n == 0xFA:
            if not args:
                return 'Set temperature compensation'
            return 'Temperature compensation %s %%/°C (APC0 0x%02X)' % ('-0.11' if args[0] & 0x80 else '-0.05', args[0])
        return super()._decode_cmd(n, args)
