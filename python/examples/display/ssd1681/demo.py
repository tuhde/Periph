# SSD1681 demo: status card on a Waveshare 1.54inch e-Paper (B/C) V2 (200 x 200), Raspberry Pi Pico.
# Wiring: DIN=GP19, CLK=GP18, CS=GP17, DC=GP20, RST=GP21, BUSY=GP22.
# Each refresh blocks the interpreter for several seconds; the printed times include the BUSY wait.
import time
from machine import SPI, Pin
from periph.connection.display_micropython import DisplayConnection
from periph.connection.input_pin import MicroPythonPin
from periph.connection.output_pin import MicroPythonOutputPin
from periph.chips.display.ssd1681 import SSD1681Full

spi = SPI(0, baudrate=4_000_000, polarity=0, phase=0)               # Create SPI bus, (id=0, baud=4 MHz, mode=0)
cs = MicroPythonOutputPin(17)                                        # Create CS# pin, (pin=17) → OutputPin
dc = MicroPythonOutputPin(20)                                        # Create D/C# pin, (pin=20) → OutputPin
res = MicroPythonOutputPin(21)                                       # Create RES# pin, (pin=21) → OutputPin
busy = MicroPythonPin(Pin(22, Pin.IN))                               # Create BUSY pin, (pin=22) → InputPin
connection = DisplayConnection(spi, cs, dc, res, busy,
                               reset_pulse_us=10000)                 # Create display connection, (spi, cs, dc, res, busy, reset_pulse_us=200 µs)
epd = SSD1681Full(connection, height=200)                            # Create SSD1681 driver, (connection, width=200, height=200, busy_timeout_ms=30000 ms)

# --- Compose the status card in the framebuffer ---
# White page with a one-pixel black border and a red header bar across the top 30 rows.
epd.clear(SSD1681Full.WHITE)                                         # Fill framebuffer, (color=WHITE)
epd.draw_rect(0, 0, 200, 200, SSD1681Full.BLACK)                     # Draw rectangle, (x, y, w, h, color=BLACK, fill=False)
epd.draw_rect(0, 0, 200, 30, SSD1681Full.RED, True)                  # Draw rectangle, (x, y, w, h, color=BLACK, fill=False)

# --- Bar chart of six values ---
# Axes first, then one filled bar per value.
values = [45, 80, 60, 135, 105, 70]
epd.draw_line(14, 185, 190, 185, SSD1681Full.BLACK)                  # Draw line, (x0, y0, x1, y1, color=BLACK)
epd.draw_line(14, 40, 14, 185, SSD1681Full.BLACK)                    # Draw line, (x0, y0, x1, y1, color=BLACK)
for i, v in enumerate(values):
    epd.draw_rect(20 + i * 24, 240 - v, 16, v, SSD1681Full.BLACK, True)  # Draw rectangle, (x, y, w, h, color=BLACK, fill=False)

# --- First full update ---
# show() writes both RAM planes and blocks until BUSY goes low again.
start = time.ticks_ms()
epd.show()                                                           # Refresh panel, () → None
print('show took', time.ticks_diff(time.ticks_ms(), start) / 1000, 's')

# --- Change one bar and rewrite only its columns ---
# The third bar drops to a new value. show_region() sends only that window to RAM;
# the waveform is still a full one, so the whole panel flashes.
epd.draw_rect(80, 40, 20, 145, SSD1681Full.WHITE, True)              # Draw rectangle, (x, y, w, h, color=BLACK, fill=False)
epd.draw_rect(80, 155, 20, 30, SSD1681Full.BLACK, True)              # Draw rectangle, (x, y, w, h, color=BLACK, fill=False)
start = time.ticks_ms()
epd.show_region(80, 40, 20, 145)                                     # Write a RAM window and refresh, (x, y, w, h)
print('show_region took', time.ticks_diff(time.ticks_ms(), start) / 1000, 's')
start = time.ticks_ms()
epd.wait_busy()                                                      # Wait for BUSY low, (timeout_ms=30000 ms) → None
print('BUSY wait took', time.ticks_diff(time.ticks_ms(), start), 'ms')

# --- Keep the image, power down ---
# The picture stays without power; deep sleep stops the controller drawing current.
epd.sleep()                                                          # Enter deep sleep, (retain_ram=True)
