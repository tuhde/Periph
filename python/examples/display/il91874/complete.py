# IL91874 complete example: every Full method, 320 x 300 B/W e-paper panel on a Raspberry Pi Pico.
# Wiring: DIN=GP19, CLK=GP18, CS=GP17, DC=GP20, RST=GP21, BUSY=GP22, DOUT (optional) = GP16 (MISO)
# through a ~1 kOhm resistor from DIN, for the read_* calls. Each refresh blocks tens of seconds.
from machine import SPI, Pin
from periph.connection.display_base import WireMode
from periph.connection.display_micropython import DisplayConnection
from periph.connection.input_pin import MicroPythonPin
from periph.connection.output_pin import MicroPythonOutputPin
from periph.chips.display.il91874 import IL91874Full

spi = SPI(0, baudrate=1_000_000, polarity=0, phase=0)               # Create SPI bus, (id=0, baud=1 MHz, mode=0)
cs = MicroPythonOutputPin(17)                                        # Create CS# pin, (pin=17) → OutputPin
dc = MicroPythonOutputPin(20)                                        # Create D/C# pin, (pin=20) → OutputPin
res = MicroPythonOutputPin(21)                                       # Create RES# pin, (pin=21) → OutputPin
busy = MicroPythonPin(Pin(22, Pin.IN))                               # Create BUSY_N pin, (pin=22) → InputPin
connection = DisplayConnection(spi, cs, dc, res, busy,
                               wire_mode=WireMode.HALF_DUPLEX_PIN)   # Create display connection, (spi, cs, dc, res, busy, wire_mode)

epd = IL91874Full(connection)                                        # Create IL91874 driver, (connection, width=320, height=300, busy_timeout_ms=30000)
                                                                     # reset, PSR 0x1F (B/W), TRES, CDI 0x97; panel unchanged until show()
epd.clear(IL91874Full.WHITE)                                         # Fill framebuffer, (color=WHITE)
                                                                     # framebuffer set to white
epd.set_pixel(5, 5, IL91874Full.BLACK)                               # Set one pixel, (x, y, color=BLACK)
                                                                     # clears the framebuffer bit for that pixel
epd.draw_rect(20, 20, 100, 60, IL91874Full.BLACK, True)              # Draw rectangle, (x, y, w, h, color=BLACK, fill=False)
                                                                     # filled black block
epd.draw_line(0, 0, 319, 299, IL91874Full.BLACK)                     # Draw line, (x0, y0, x1, y1, color=BLACK)
                                                                     # Bresenham diagonal
epd.blit(150, 20, b'\xff\x81\x81\xff', 8, 4)                         # Copy 1-bpp bitmap, (x, y, data, w, h, color=BLACK)
                                                                     # 8 x 4 box, MSB first
colour = epd.get_pixel(30, 30)                                       # Read framebuffer pixel, (x, y) → int colour
                                                                     # BLACK here
epd.set_mode(IL91874Full.MODE_KW)                                    # Select pixel mode, (mode=MODE_KW)
                                                                     # PSR.BWR set: black/white (MODE_KWR selects black/white/red)
epd.set_flip(False, False)                                           # Mirror output, (horizontal, vertical)
                                                                     # PSR.SHL / UD at power-on values
epd.set_power(10.0, 10.0, 3.0, 16.0)                                 # Set source/gate power, (vsh V, vsl V, vshr V, vgh=16.0 V)
                                                                     # PWR: +-10 V sources, +-16 V gates
epd.set_osc(0, 60)                                                   # Set oscillator, (sel_div 0–3, sel_f 0–63)
                                                                     # power-on value 0x3C = 76.29 Hz
epd.set_soft_start(0x17, 0x17, 0x17)                                 # Set booster soft start, (a, b, c)
                                                                     # vendor BTST phases
epd.set_power_off_delays(5, 5, 5)                                      # Set power-off delays, (vsh_ms, vsl_ms, vshr_ms: 5/10/20/40)
                                                                     # PFS power-on value (5 ms each)
epd.set_interval(7)                                                  # Set VCOM/data interval, (cdi 0–15, border=2, polarity=1)
                                                                     # keeps DDX = 01 so the framebuffer mapping holds
epd.set_temperature_sensor(False, 0)                                 # Select temperature sensor, (external, offset -7..7 °C)
                                                                     # internal sensor, no offset; sent after PON
status = epd.read_status()                                           # Read FLG, () → int bitfield
                                                                     # needs DOUT wired (half-duplex)
temperature = epd.read_temperature()                                 # Read sensor, () → int °C
                                                                     # signed internal temperature
revision = epd.read_revision()                                       # Read REV, () → int
                                                                     # LUT_REV
epd.show()                                                           # Refresh panel, () → None
                                                                     # DTM1 (OLD), DTM2 (NEW), PON, DRF, POF; blocks tens of seconds
epd.draw_rect(40, 100, 80, 40, IL91874Full.BLACK, True)              # Draw rectangle, (x, y, w, h, color=BLACK, fill=False)
epd.show_region(40, 100, 80, 40)                                     # Refresh a window, (x, y, w, h, data_follow_vcom=False)
                                                                     # PDTM1/PDTM2 + PDRF: only the window is written and refreshed
ready = epd.wait_busy(1000)                                          # Wait for BUSY_N high, (timeout_ms) → bool
                                                                     # True when the controller is idle
epd.send_command(0x50, b'\x97')                                        # Send raw command, (command, data=b'')
                                                                     # rewrites CDI with its B/W value
epd.sleep()                                                          # Enter deep sleep, () → None
epd.wake()                                                           # Reset and re-initialise, () → None
                                                                     # framebuffer is kept
print('===DONE: 0 passed, 0 failed===')
