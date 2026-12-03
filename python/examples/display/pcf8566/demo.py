"""Demo for the PCF8566 — digital clock.

Shows HH.MM.SS on six 7-segment digits once per second, switches to 1 Hz
blinking after a simulated "set" press, demonstrates alternate-bank
blinking in static mode and finishes with power-saving, disable and clear.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.display.pcf8566 import PCF8566Full, SEVEN_SEG, SEG_DP, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=100_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
time.sleep_ms(1)                                         # >= 1 ms after power-on
lcd = PCF8566Full(connection)                            # Create PCF8566 driver, (connection)


def show_time():
    _, _, _, hh, mm, ss = time.localtime()[:6]
    digits = (hh // 10, hh % 10, mm // 10, mm % 10, ss // 10, ss % 10)
    data = bytearray()
    for i, d in enumerate(digits):
        seg = SEVEN_SEG[d]
        if i in (1, 3):
            seg |= SEG_DP                                # decimal points as separators
        data.append(seg)
    lcd.write_raw(0, data)                               # Write raw display data, (address 0–23, data) → None
    print('{:02d}.{:02d}.{:02d}'.format(hh, mm, ss))


# --- Clock: HH.MM.SS once per second ---
# Six digits in 1:4 mode take one byte each (two RAM columns per digit), so
# one write_raw() from address 0 updates the whole time in one transaction.
for _ in range(10):
    show_time()
    time.sleep(1)

# --- "Set" pressed: blink at 1 Hz while the time is being set ---
# The chip blinks by itself; the host keeps updating the RAM as before.
lcd.set_blink(PCF8566Full.BLINK_1_HZ)                    # Set blinking, (frequency 0–3, alternate_bank=False) → None
for _ in range(5):
    show_time()
    time.sleep(1)
lcd.set_blink(PCF8566Full.BLINK_OFF)                     # Set blinking, (frequency 0–3, alternate_bank=False) → None

# --- Alternate-bank blinking in static mode ---
# In static mode only RAM bit 0 drives BP0, so bank 1 (bit 2) is free for a
# second image; with alternate-bank blinking the chip swaps the two banks
# at the blink rate. Each byte covers eight segment outputs.
lcd.set_mode(1, PCF8566Full.BIAS_1_2)                    # Set drive mode, (backplanes 1–4, bias=0) → None
print('columns per byte:', lcd.columns_per_byte())      # Columns per data byte, () → int
lcd.set_bank(0, 0)                                       # Select RAM banks, (input_bank 0/1, output_bank 0/1) → None
lcd.write_raw(0, bytes([0x55, 0x55, 0x55]))              # Write raw display data, (address 0–23, data) → None
lcd.set_bank(1, 0)                                       # Select RAM banks, (input_bank 0/1, output_bank 0/1) → None
lcd.write_raw(0, bytes([0xAA, 0xAA, 0xAA]))              # Write raw display data, (address 0–23, data) → None
lcd.set_blink(PCF8566Full.BLINK_1_HZ, True)              # Set blinking, (frequency 0–3, alternate_bank=False) → None
time.sleep(5)

# --- Shut down: power-saving, blank, clear ---
# Power-saving needs the slower 21–48 kHz clock; then the display is blanked
# and the RAM cleared, leaving the chip ready for the next start.
lcd.set_blink(PCF8566Full.BLINK_OFF)                     # Set blinking, (frequency 0–3, alternate_bank=False) → None
lcd.set_bank(0, 0)                                       # Select RAM banks, (input_bank 0/1, output_bank 0/1) → None
lcd.set_power_saving(True)                               # Set power-saving mode, (on) → None
lcd.disable()                                            # Disable the display, () → None
lcd.clear()                                              # Clear the display RAM, () → None
print('done')
