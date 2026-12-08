# SSD1680 complete example: every Full method, Waveshare 2.7inch e-Paper (B) V2 on a Raspberry Pi Pico.
# Wiring: DIN=GP19, CLK=GP18, CS=GP17, DC=GP20, RST=GP21, BUSY=GP22.
# Each refresh blocks the interpreter for several seconds (about 15 s on three-colour panels).
from machine import SPI, Pin
from periph.connection.display_micropython import DisplayConnection
from periph.connection.input_pin import MicroPythonPin
from periph.connection.output_pin import MicroPythonOutputPin
from periph.chips.display.ssd1680 import SSD1680Full

spi = SPI(0, baudrate=4_000_000, polarity=0, phase=0)               # Create SPI bus, (id=0, baud=4 MHz, mode=0)
cs = MicroPythonOutputPin(17)                                        # Create CS# pin, (pin=17) → OutputPin
dc = MicroPythonOutputPin(20)                                        # Create D/C# pin, (pin=20) → OutputPin
res = MicroPythonOutputPin(21)                                       # Create RES# pin, (pin=21) → OutputPin
busy = MicroPythonPin(Pin(22, Pin.IN))                               # Create BUSY pin, (pin=22) → InputPin
connection = DisplayConnection(spi, cs, dc, res, busy,
                               reset_pulse_us=10000)                 # Create display connection, (spi, cs, dc, res, busy, reset_pulse_us=200 µs)

epd = SSD1680Full(connection, height=264)                            # Create SSD1680 driver, (connection, width=176, height=296, busy_timeout_ms=30000 ms)
                                                                     # reset and initialisation; panel unchanged until show()
epd.clear(SSD1680Full.WHITE)                                         # Fill framebuffer, (color=WHITE)
                                                                     # B/W plane white, red plane empty
epd.set_pixel(5, 5, SSD1680Full.BLACK)                               # Set one pixel, (x, y, color=BLACK)
                                                                     # clears the B/W bit for that pixel
epd.draw_rect(20, 20, 100, 60, SSD1680Full.RED, True)                # Draw rectangle, (x, y, w, h, color=BLACK, fill=False)
                                                                     # filled red block, allocates the red plane
epd.draw_line(0, 0, 175, 263, SSD1680Full.BLACK)                     # Draw line, (x0, y0, x1, y1, color=BLACK)
                                                                     # Bresenham diagonal
epd.blit(130, 20, b'\xff\x81\x81\xff', 8, 4)                         # Copy 1-bpp bitmap, (x, y, data, w, h, color=BLACK)
                                                                     # 8 x 4 box, MSB first
colour = epd.get_pixel(30, 30)                                       # Read framebuffer pixel, (x, y) → int colour
                                                                     # RED here
epd.set_flip(False, False)                                           # Mirror output, (horizontal, vertical)
                                                                     # data entry X+/Y+, the default orientation
epd.set_update_mode(SSD1680Full.MODE_COLOR)                          # Select update mode, (mode)
                                                                     # three-colour waveform, sequence 0xF7
epd.show()                                                           # Refresh panel, () → None
                                                                     # writes both planes, updates, waits for BUSY
epd.draw_rect(40, 100, 80, 40, SSD1680Full.BLACK, True)              # Draw rectangle, (x, y, w, h, color=BLACK, fill=False)
                                                                     # changes the framebuffer only
epd.show_region(40, 100, 80, 40)                                     # Write a RAM window and refresh, (x, y, w, h)
                                                                     # less SPI traffic, same refresh time
epd.refresh()                                                        # Refresh from RAM, () → None
                                                                     # re-runs the update without writing RAM
epd.wait_busy(1000)                                                  # Wait for BUSY low, (timeout_ms=30000 ms) → None
                                                                     # raises TimeoutError when BUSY stays high

# The settings below are not followed by a refresh: voltages and waveforms are panel
# specific, and wake() restores the initialisation values.
epd.set_gate_scan(False, False, False)                               # Set gate scan order, (gd, sm, tb)
                                                                     # driver output control B[2:0] = 0
epd.set_gate_voltage(20.0)                                           # Set VGH, (volts 10–20 V)
                                                                     # 0.5 V steps
epd.set_source_voltage(15.0, 5.0, -15.0)                             # Set source voltages, (vsh1 V, vsh2 V, vsl V)
                                                                     # the power-on values
epd.set_vcom(-2.0)                                                   # Set VCOM, (volts -0.2 – -3.0 V)
                                                                     # 0.1 V steps
epd.set_border(0x05)                                                 # Set border waveform, (value)
                                                                     # border follows the white LUT
epd.set_soft_start(0x8B, 0x9C, 0x96, 0x0F)                           # Set booster soft start, (a, b, c, d)
                                                                     # the power-on values
epd.set_temperature_sensor(True)                                     # Select temperature sensor, (internal)
                                                                     # on-chip sensor
epd.write_temperature(25.0)                                          # Write temperature register, (celsius °C)
                                                                     # 12-bit value, 1/16 °C per LSB
epd.set_source_output_mode(False)                                    # Select source range, (narrow)
                                                                     # S0 to S175
epd.write_lut(bytes(153))                                            # Load a user waveform, (lut 153 or 159 bytes)
                                                                     # placeholder: use the panel maker's table
epd.send_command(0x7F)                                               # Send raw command, (command, data=b'')
                                                                     # NOP
epd.sleep(retain_ram=False)                                          # Enter deep sleep, (retain_ram=True)
                                                                     # mode 2: RAM content is lost
epd.wake()                                                           # Reset and re-initialise, () → None
                                                                     # framebuffer kept, OTP waveform restored
epd.sleep()                                                          # Enter deep sleep, (retain_ram=True)
                                                                     # leave the controller powered down
print('===DONE: 0 passed, 0 failed===')
