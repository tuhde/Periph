"""Complete example for the PCF8566 — every API method once."""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.display.pcf8566 import PCF8566Full, SEVEN_SEG, SEG_DP, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=100_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
time.sleep_ms(1)                                         # >= 1 ms after power-on
lcd = PCF8566Full(connection)                            # Create PCF8566 driver, (connection)
                                                         # 1:4 mux, 1/3 bias, display on, RAM cleared
lcd.set_digit_7seg(0, SEVEN_SEG[1] | SEG_DP)             # Write one digit, (position 0–11, segments) → None
                                                         # "1." at RAM column 0 (two columns per digit)
lcd.write_raw(2, bytes([SEVEN_SEG[2], SEVEN_SEG[3]]))    # Write raw display data, (address 0–23, data) → None
                                                         # "23" at columns 2–5, one byte per digit in 1:4 mode
time.sleep(1)
lcd.disable()                                            # Disable the display, () → None
                                                         # blanks the panel, RAM is kept
time.sleep(1)
lcd.enable()                                             # Enable the display, () → None
                                                         # shows the RAM contents again
lcd.set_blink(PCF8566Full.BLINK_2_HZ)                    # Set blinking, (frequency 0–3, alternate_bank=False) → None
                                                         # blinks the whole display at about 2 Hz
time.sleep(2)
lcd.set_blink(PCF8566Full.BLINK_OFF)                     # Set blinking, (frequency 0–3, alternate_bank=False) → None
                                                         # stops blinking
lcd.set_power_saving(True)                               # Set power-saving mode, (on) → None
                                                         # LP = 1: lower current, needs the slower clock
lcd.set_power_saving(False)                              # Set power-saving mode, (on) → None
                                                         # back to normal mode
lcd.device_select(0)                                     # Select device, (subaddress 0–7) → None
                                                         # subaddress counter for cascaded drivers
lcd.set_mode(1, PCF8566Full.BIAS_1_2)                    # Set drive mode, (backplanes 1–4, bias=0) → None
                                                         # static drive, 1/2 bias; E and LP are kept
print('columns per byte:', lcd.columns_per_byte())      # Columns per data byte, () → int
                                                         # 8 in static mode
lcd.set_bank(1, 0)                                       # Select RAM banks, (input_bank 0/1, output_bank 0/1) → None
                                                         # write to bank 1 while bank 0 stays displayed
lcd.set_bank(0, 0)                                       # Select RAM banks, (input_bank 0/1, output_bank 0/1) → None
                                                         # write to and display bank 0
lcd.set_mode(4, PCF8566Full.BIAS_1_3)                    # Set drive mode, (backplanes 1–4, bias=0) → None
                                                         # back to 1:4 multiplex, 1/3 bias
lcd.clear()                                              # Clear the display RAM, () → None
                                                         # zero bytes over all 24 columns
