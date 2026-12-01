"""Demo for the BU9796 — segment tester.

Lights every segment one by one (all SEG x COM, 100 ms each), flashes all
pixels on and off, sweeps the contrast through EVR 0-31, steps through the
80/71/64/50 Hz frame rates, toggles line/frame inversion, prints REG1 and
REG2 after each change and finishes with the display off.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.display.bu9796 import BU9796Full, I2C_ADDRESS, SEGMENTS, COMMONS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=100_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
lcd = BU9796Full(connection)                             # Create BU9796 Full driver, (connection)


def show_registers(label):
    reg1 = lcd.read_register(1)                          # Read register, (which 1–2) → int
    reg2 = lcd.read_register(2)                          # Read register, (which 1–2) → int
    print('{:<16} REG1=0x{:02X} REG2=0x{:02X}'.format(label, reg1, reg2))


# --- Walk every segment ---
# Each SEG x COM crossing is one bit of the 15-byte RAM; lighting them one
# at a time shows which glass segment hangs on which driver pin.
for seg in range(SEGMENTS):
    for com in range(COMMONS):
        lcd.set_segment(seg, com, True)                  # Set one segment, (seg 0–14, com 0–7, on bool) → None
        time.sleep(0.1)
        lcd.set_segment(seg, com, False)                 # Clear one segment, (seg 0–14, com 0–7, on bool) → None
show_registers('after walk')

# --- All pixels on / off ---
# APCTL overrides the RAM without touching it.
lcd.all_pixels('on')                                     # All-pixel mode, (mode 'normal'/'on'/'off') → None
time.sleep(1)
lcd.all_pixels('off')                                    # All-pixel mode, (mode 'normal'/'on'/'off') → None
time.sleep(1)
lcd.all_pixels('on')                                     # All-pixel mode, (mode 'normal'/'on'/'off') → None
show_registers('all pixels on')

# --- Contrast sweep ---
# EVR 0 drives V0 = VLCD; each step lowers V0 towards 0.49 x VLCD.
for evr in range(32):
    lcd.set_contrast(evr)                                # Set EVR, (evr 0–31) → None
    time.sleep(0.1)
lcd.set_contrast(0)                                      # Set EVR, (evr 0–31) → None
show_registers('contrast 0')

# --- Frame frequencies ---
# Lower frame rates save power but may flicker.
for hz in (80, 71, 64, 50):
    lcd.set_frame_rate(hz)                               # Set frame frequency, (hz 80/71/64/50/233/197/160/122) → None
    time.sleep(1)
    show_registers('{} Hz'.format(hz))
lcd.set_frame_rate(80)                                   # Set frame frequency, (hz 80/71/64/50/233/197/160/122) → None

# --- Inversion mode ---
lcd.set_inversion(True)                                  # Set drive waveform, (line bool) → None
show_registers('line inversion')
time.sleep(1)
lcd.set_inversion(False)                                 # Set drive waveform, (line bool) → None
show_registers('frame inversion')

lcd.all_pixels('normal')                                 # All-pixel mode, (mode 'normal'/'on'/'off') → None
lcd.display_off()                                        # Display off, () → None
show_registers('display off')
