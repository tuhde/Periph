# UC8179 complete example: every Full method, 800 x 600 B/W/R e-paper panel on a Raspberry Pi Pico.
# Wiring: DIN=GP19, CLK=GP18, CS=GP17, DC=GP20, RST=GP21, BUSY=GP22, DOUT (optional) = GP16 (MISO)
# through a ~1 kOhm resistor from DIN, for the read_* calls. Each refresh blocks tens of seconds.
from machine import SPI, Pin
from periph.connection.display_base import WireMode
from periph.connection.display_micropython import DisplayConnection
from periph.connection.input_pin import MicroPythonPin
from periph.connection.output_pin import MicroPythonOutputPin
from periph.chips.display.uc8179 import UC8179Full

spi = SPI(0, baudrate=1_000_000, polarity=0, phase=0)               # Create SPI bus, (id=0, baud=1 MHz, mode=0)
cs = MicroPythonOutputPin(17)                                        # Create CS# pin, (pin=17) → OutputPin
dc = MicroPythonOutputPin(20)                                        # Create D/C# pin, (pin=20) → OutputPin
res = MicroPythonOutputPin(21)                                       # Create RES# pin, (pin=21) → OutputPin
busy = MicroPythonPin(Pin(22, Pin.IN))                               # Create BUSY_N pin, (pin=22) → InputPin
connection = DisplayConnection(spi, cs, dc, res, busy,
                               wire_mode=WireMode.HALF_DUPLEX_PIN)   # Create display connection, (spi, cs, dc, res, busy, wire_mode)

epd = UC8179Full(connection)                                        # Create UC8179 driver, (connection, width=800, height=600, busy_timeout_ms=60000)
                                                                     # reset, PSR 0x0F, CDI 0x31 0x07; panel unchanged until show()
epd.clear(UC8179Full.WHITE)                                         # Fill framebuffer, (color=WHITE)
                                                                     # both planes set to white
epd.set_pixel(5, 5, UC8179Full.BLACK)                               # Set one pixel, (x, y, color=BLACK)
                                                                     # clears the B/W bit for that pixel
epd.draw_rect(20, 20, 100, 60, UC8179Full.RED, True)                # Draw rectangle, (x, y, w, h, color=BLACK, fill=False)
                                                                     # filled red block
epd.draw_line(0, 0, 799, 599, UC8179Full.BLACK)                     # Draw line, (x0, y0, x1, y1, color=BLACK)
                                                                     # Bresenham diagonal
epd.blit(150, 20, b'\xff\x81\x81\xff', 8, 4)                         # Copy 1-bpp bitmap, (x, y, data, w, h, color=BLACK)
                                                                     # 8 x 4 box, MSB first
colour = epd.get_pixel(30, 30)                                       # Read framebuffer pixel, (x, y) → int colour
                                                                     # RED here
epd.set_mode(UC8179Full.MODE_KWR)                                   # Select pixel mode, (mode=MODE_KWR)
                                                                     # PSR.KW/R cleared: black/white/red
epd.set_flip(False, False)                                           # Mirror output, (horizontal, vertical)
                                                                     # PSR.SHL / UD at power-on values
epd.set_power(10.0, 10.0, 10.0, 20.0)                                # Set source/gate power, (vdh V, vdl V, vdhr V, vgh=20.0 V)
                                                                     # PWR: +-10 V sources, +-20 V gates
epd.set_frame_rate(50)                                               # Set frame rate, (hz 5–200)
                                                                     # nearest FRS entry (50 Hz)
epd.set_soft_start(0x17, 0x17, 0x17, 0x17)                               # Set booster soft start, (a, b, c1, c2)
                                                                     # vendor BTST phases
epd.set_interval(7)                                                  # Set VCOM/data interval, (cdi 0–15, border=3, polarity=1)
                                                                     # keeps DDX = 01 so the framebuffer mapping holds
epd.set_temperature_sensor(False, 0)                                 # Select temperature sensor, (external, offset -8..7 °C)
                                                                     # internal sensor, no offset
status = epd.read_status()                                           # Read FLG, () → int bitfield
                                                                     # needs DOUT wired (half-duplex)
temperature = epd.read_temperature()                                 # Read sensor, () → int °C
                                                                     # signed internal temperature
revision = epd.read_revision()                                       # Read REV, () → (prod_rev, lut_rev, chip_rev)
                                                                     # PROD_REV, LUT_REV and CHIP_REV as integers
epd.show()                                                           # Refresh panel, () → None
                                                                     # DTM1, DTM2, PON, DRF, POF; blocks tens of seconds
epd.draw_rect(40, 100, 80, 40, UC8179Full.BLACK, True)              # Draw rectangle, (x, y, w, h, color=BLACK, fill=False)
epd.show_region(40, 100, 80, 40)                                     # Refresh a window, (x, y, w, h)
                                                                     # sends only the window's rows (RAM saving)
ready = epd.wait_busy(1000)                                          # Wait for BUSY_N high, (timeout_ms) → bool
                                                                     # True when the controller is idle
epd.send_command(0x50, b'\x31\x07')                                      # Send raw command, (command, data=b'')
                                                                     # rewrites CDI with its default
epd.sleep()                                                          # Enter deep sleep, () → None
epd.wake()                                                           # Reset and re-initialise, () → None
                                                                     # framebuffer is kept
print('===DONE: 0 passed, 0 failed===')
