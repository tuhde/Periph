# IL0376F complete example: every Full method, 200 x 300 B/W/red e-paper panel on a Raspberry Pi Pico.
# Wiring: DIN=GP19, CLK=GP18, CS=GP17, DC=GP20, RST=GP21, BUSY=GP22, DOUT (optional) = GP16 (MISO)
# through a ~1 kOhm resistor from DIN, for the read_* calls. Each refresh blocks tens of seconds.
from machine import SPI, Pin
from periph.connection.display_base import WireMode
from periph.connection.display_micropython import DisplayConnection
from periph.connection.input_pin import MicroPythonPin
from periph.connection.output_pin import MicroPythonOutputPin
from periph.chips.display.il0376f import IL0376FFull

# The chip has no OTP waveform: WAVEFORM must be the module vendor's eight 15-byte LUTs (0x20..0x27).
# This all-zero placeholder drives nothing; replace it before expecting a picture.
WAVEFORM = bytes(120)

spi = SPI(0, baudrate=1_000_000, polarity=0, phase=0)               # Create SPI bus, (id=0, baud=1 MHz, mode=0)
cs = MicroPythonOutputPin(17)                                        # Create CS# pin, (pin=17) → OutputPin
dc = MicroPythonOutputPin(20)                                        # Create D/C# pin, (pin=20) → OutputPin
res = MicroPythonOutputPin(21)                                       # Create RES# pin, (pin=21) → OutputPin
busy = MicroPythonPin(Pin(22, Pin.IN))                               # Create BUSY_N pin, (pin=22) → InputPin
connection = DisplayConnection(spi, cs, dc, res, busy,
                               wire_mode=WireMode.HALF_DUPLEX_PIN)   # Create display connection, (spi, cs, dc, res, busy, wire_mode)

epd = IL0376FFull(connection, WAVEFORM)                              # Create IL0376F driver, (connection, waveform, width=200, height=300, busy_timeout_ms=30000)
                                                                     # reset, PSR 0xDF (K/W), PWR, TRES, CDI 0x17, TSE, the eight LUTs; panel unchanged until show()
epd.clear(IL0376FFull.WHITE)                                         # Fill framebuffer, (color=WHITE)
                                                                     # framebuffer set to white
epd.set_pixel(5, 5, IL0376FFull.BLACK)                               # Set one pixel, (x, y, color=BLACK)
                                                                     # writes level 0 into the 2-bpp plane
epd.draw_rect(20, 20, 100, 60, IL0376FFull.GRAY1, True)              # Draw rectangle, (x, y, w, h, color=BLACK, fill=False)
                                                                     # filled Gray1 block (BLACK, GRAY1, GRAY2, WHITE)
epd.draw_line(0, 0, 199, 299, IL0376FFull.BLACK)                     # Draw line, (x0, y0, x1, y1, color=BLACK)
                                                                     # Bresenham diagonal
epd.blit(150, 20, b'\xff\x81\x81\xff', 8, 4)                         # Copy 1-bpp bitmap, (x, y, data, w, h, color=BLACK)
                                                                     # 8 x 4 box, MSB first
colour = epd.get_pixel(30, 30)                                       # Read framebuffer pixel, (x, y) → int colour
                                                                     # GRAY1 here
epd.set_mode(IL0376FFull.MODE_KWR)                                   # Select pixel mode, (mode=MODE_KW)
                                                                     # PSR.KWR cleared: LUT1 + LUT2, RED becomes available
epd.draw_rect(20, 100, 60, 20, IL0376FFull.RED, True)                # Draw rectangle, (x, y, w, h, color=BLACK, fill=False)
                                                                     # red plane allocated, white under the red pixels
epd.set_flip(False, False)                                           # Mirror output, (horizontal, vertical)
                                                                     # PSR.SHL / UD at power-on values
epd.set_power(3, 20, 4.0, -4.0)                                      # Set power, (rvshls 0-3, vgh=20 V, vdps=4.0 V, vdns=-4.0 V)
                                                                     # PWR: +-15 V sources, 20 V gate, red levels +-4 V
epd.set_frame_rate(50)                                               # Set frame rate, (hz) → nearest PLL M/N value
                                                                     # M5/N2, the power-on 50 Hz
epd.set_soft_start(0x0F, 0x0E, 0x0D)                                 # Set booster soft start, (a, b, c)
                                                                     # power-on BTST phases
epd.set_interval(7)                                                  # Set VCOM/data interval, (cdi 0-15, border_floating=False, ddx=1)
                                                                     # keeps DDX = 1 so the framebuffer mapping holds
epd.set_temperature_sensor(True)                                     # Select temperature sensor, (external)
                                                                     # TSE 0x80: external LM75 (the initialisation default)
epd.set_waveform(WAVEFORM)                                           # Replace the eight LUTs, (waveform)
                                                                     # writes 0x20..0x27 again
status = epd.read_status()                                           # Read FLG, () → int bitfield
                                                                     # needs DOUT wired (half-duplex)
temperature = epd.read_temperature()                                 # Read sensor, () → int degC
                                                                     # external LM75 value, D[10:0] / 8
revision = epd.read_revision()                                       # Read REV, () → int
low_power = epd.read_low_power()                                     # Read LPD, () → bool
                                                                     # True when VDD < 2.5 V
vcom = epd.read_vcom()                                               # Read measured VCOM, () → float V
epd.show()                                                           # Refresh panel, () → None
                                                                     # DTM1, DTM2, PON, DRF, POF; blocks until BUSY_N is high
ready = epd.wait_busy(1000)                                          # Wait for BUSY_N high, (timeout_ms) → bool
                                                                     # True when the controller is idle
epd.send_command(0x50, b'\x17')                                      # Send raw command, (command, data=b'')
                                                                     # rewrites CDI with its power-on value
epd.sleep()                                                          # Power off, () → None
epd.wake()                                                           # Reset and re-initialise, () → None
                                                                     # LUTs rewritten, framebuffer kept
print('===DONE: 0 passed, 0 failed===')
