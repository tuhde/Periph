# IL3820 complete example: every Full method, IL3820 e-paper panel (128 x 296, believed) on a Raspberry Pi Pico.
# Wiring: DIN=GP19, CLK=GP18, CS=GP17, DC=GP20, RST=GP21, BUSY=GP22.
# Each refresh blocks the interpreter for several seconds.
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
                                                                     # reset and initialisation; panel unchanged until show()
epd.clear(IL3820Full.WHITE)                                         # Fill framebuffer, (color=WHITE)
                                                                     # whole framebuffer white
epd.set_pixel(5, 5, IL3820Full.BLACK)                               # Set one pixel, (x, y, color=BLACK)
                                                                     # clears the bit for that pixel
epd.draw_rect(20, 20, 80, 60, IL3820Full.BLACK, True)               # Draw rectangle, (x, y, w, h, color=BLACK, fill=False)
                                                                     # filled black block
epd.draw_line(0, 0, 127, 295, IL3820Full.BLACK)                     # Draw line, (x0, y0, x1, y1, color=BLACK)
                                                                     # Bresenham diagonal
epd.blit(100, 20, b'\xff\x81\x81\xff', 8, 4)                         # Copy 1-bpp bitmap, (x, y, data, w, h, color=BLACK)
                                                                     # 8 x 4 box, MSB first
colour = epd.get_pixel(30, 30)                                       # Read framebuffer pixel, (x, y) → int colour
                                                                     # BLACK here
epd.set_flip(False, False)                                           # Mirror output, (horizontal, vertical)
                                                                     # data entry X+/Y+, the default orientation
epd.set_temperature(25.0)                                             # Set OTP waveform temperature, (celsius °C)
                                                                     # host value, written to the temperature register (0x1A) before each update
epd.use_external_sensor(False)                                       # Select temperature source, (enabled)
                                                                     # false: host temperature; true: I2C sensor on TSCL/TSDA (0x1D)
epd.set_initial_display(True)                                        # Include the initial display stage, (enabled)
                                                                     # true: full-screen flash first (0xFF); false: differential update (0xF7)
epd.set_initial_update(1, False, 0)                                  # Display update control 1, (option 0–3, bypass=False, bypass_value=0)
                                                                     # power-on value: GS0 -> GS1
epd.show()                                                           # Refresh panel, () → None
                                                                     # writes the RAM, updates, waits for BUSY, syncs the history buffer
epd.draw_rect(40, 100, 40, 40, IL3820Full.WHITE, True)              # Draw rectangle, (x, y, w, h, color=BLACK, fill=False)
                                                                     # changes the framebuffer only
epd.show_region(40, 100, 40, 40)                                     # Write a RAM window and refresh, (x, y, w, h)
                                                                     # less SPI traffic, same refresh time
epd.refresh()                                                        # Refresh from RAM, () → None
                                                                     # re-runs the update without rewriting the picture
epd.wait_busy(1000)                                                  # Wait for BUSY low, (timeout_ms=30000 ms) → None
                                                                     # raises TimeoutError when BUSY stays high

# The settings below are not followed by a refresh: voltages and waveforms are panel
# specific, and wake() restores the initialisation values.
epd.set_gate_scan(False, False, False)                               # Set gate scan order, (gd, sm, tb, start=0)
                                                                     # driver output control B[2:0] = 0
epd.set_gate_voltage(22.0, -20.0)                                    # Set VGH and VGL, (vgh 15–22 V, vgl -15 – -20 V)
                                                                     # the power-on values, 0.5 V steps
epd.set_source_voltage(15.0)                                         # Set VSH = -VSL, (volts 10–17 V)
                                                                     # the power-on value, 0.5 V steps
epd.set_vcom(0x55)                                                   # Set VCOM, (code)
                                                                     # raw register value, the datasheet has no code table
epd.set_frame_timing(2, 8)                                           # Set frame timing, (dummy_lines, gate_width)
                                                                     # power-on values
epd.set_non_overlap(10)                                              # Set gate/source non-overlap, (clocks 4–28)
                                                                     # power-on value
epd.set_border(0x33)                                                 # Set border waveform, (value)
                                                                     # border stays in the white state
epd.set_soft_start(0xCF, 0xCE, 0x8D)                                 # Set booster soft start, (a, b, c)
                                                                     # the power-on values
epd.use_otp_waveform()                                               # Use the OTP waveform, ()
                                                                     # back to the waveform selected by the temperature
epd.write_lut(bytes(30))                                             # Load a user waveform, (lut 30 bytes)
                                                                     # placeholder: use the panel maker's table
epd.send_command(0xFF)                                               # Send raw command, (command, data=b'')
                                                                     # NOP
epd.sleep()                                                          # Enter deep sleep, () → None
                                                                     # RAM content is lost
epd.wake()                                                           # Reset and re-initialise, () → None
                                                                     # framebuffer kept, OTP waveform restored
epd.sleep()                                                          # Enter deep sleep, () → None
                                                                     # leave the controller powered down
print('===DONE: 0 passed, 0 failed===')
