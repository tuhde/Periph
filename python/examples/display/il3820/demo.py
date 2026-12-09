# IL3820 demo: status card on a IL3820 e-paper panel (128 x 296, believed), Raspberry Pi Pico.
# Wiring: DIN=GP19, CLK=GP18, CS=GP17, DC=GP20, RST=GP21, BUSY=GP22.
# Each refresh blocks the interpreter for several seconds; the printed times include the BUSY wait.
import time
from machine import SPI, Pin
from periph.connection.display_micropython import DisplayConnection
from periph.connection.input_pin import MicroPythonPin
from periph.connection.output_pin import MicroPythonOutputPin
from periph.chips.display.il3820 import IL3820Full

spi = SPI(0, baudrate=4_000_000, polarity=0, phase=0)               # Create SPI bus, (id=0, baud=4 MHz, mode=0)
cs = MicroPythonOutputPin(17)                                        # Create CS# pin, (pin=17) → OutputPin
dc = MicroPythonOutputPin(20)                                        # Create D/C# pin, (pin=20) → OutputPin
res = MicroPythonOutputPin(21)                                       # Create RES# pin, (pin=21) → OutputPin
busy = MicroPythonPin(Pin(22, Pin.IN))                               # Create BUSY pin, (pin=22) → InputPin
connection = DisplayConnection(spi, cs, dc, res, busy,
                               reset_pulse_us=10000)                 # Create display connection, (spi, cs, dc, res, busy, reset_pulse_us=200 µs)
epd = IL3820Full(connection, 128, 296)                              # Create IL3820 driver, (connection, width=240, height=320, busy_timeout_ms=30000 ms)

# --- Compose the status card in the framebuffer ---
# White page with a one-pixel black border and a black header bar across the top 30 rows.
epd.clear(IL3820Full.WHITE)                                         # Fill framebuffer, (color=WHITE)
epd.draw_rect(0, 0, 128, 296, IL3820Full.BLACK)                     # Draw rectangle, (x, y, w, h, color=BLACK, fill=False)
epd.draw_rect(0, 0, 128, 30, IL3820Full.BLACK, True)                # Draw rectangle, (x, y, w, h, color=BLACK, fill=False)

# --- Bar chart of six values ---
# Axes first, then one filled bar per value.
values = [60, 110, 80, 170, 140, 95]
epd.draw_line(12, 240, 124, 240, IL3820Full.BLACK)                  # Draw line, (x0, y0, x1, y1, color=BLACK)
epd.draw_line(12, 50, 12, 240, IL3820Full.BLACK)                    # Draw line, (x0, y0, x1, y1, color=BLACK)
for i, v in enumerate(values):
    epd.draw_rect(18 + i * 18, 240 - v, 10, v, IL3820Full.BLACK, True)  # Draw rectangle, (x, y, w, h, color=BLACK, fill=False)

# --- First full update ---
# show() writes the RAM and blocks until BUSY goes low again.
start = time.ticks_ms()
epd.show()                                                           # Refresh panel, () → None
print('show took', time.ticks_diff(time.ticks_ms(), start) / 1000, 's')

# --- Change one bar and rewrite only its columns ---
# The third bar drops to a new value. show_region() sends only that window to RAM;
# the waveform is still a full one, so the whole panel flashes.
epd.draw_rect(54, 50, 10, 190, IL3820Full.WHITE, True)              # Draw rectangle, (x, y, w, h, color=BLACK, fill=False)
epd.draw_rect(54, 200, 10, 40, IL3820Full.BLACK, True)              # Draw rectangle, (x, y, w, h, color=BLACK, fill=False)
start = time.ticks_ms()
epd.show_region(54, 50, 10, 190)                                     # Write a RAM window and refresh, (x, y, w, h)
print('show_region took', time.ticks_diff(time.ticks_ms(), start) / 1000, 's')
start = time.ticks_ms()
epd.wait_busy()                                                      # Wait for BUSY low, (timeout_ms=30000 ms) → None
print('BUSY wait took', time.ticks_diff(time.ticks_ms(), start), 'ms')

# --- Keep the image, power down ---
# The picture stays without power; deep sleep stops the controller drawing current.
epd.sleep()                                                          # Enter deep sleep (RAM lost), () → None
