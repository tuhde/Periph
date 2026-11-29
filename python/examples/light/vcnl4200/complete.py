"""Complete example for the VCNL4200 — exercise every method in the public API.

Reads proximity, lux and the raw ALS / white channels, configures the ALS
(integration time, persistence, thresholds, interrupt channel, power) and the PS (resolution,
duty, integration time, persistence, multi-pulse, IRED current, thresholds,
cancellation, sunlight cancellation and protection, smart persistence, active force,
logic output, power), reads the ID and status and uses interrupt delivery.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.light.vcnl4200 import (VCNL4200Full, I2C_ADDRESS, SOURCE_ALS_HIGH,
                                         SOURCE_ALS_LOW, SOURCE_PS_CLOSE, SOURCE_PS_AWAY)

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
sensor = VCNL4200Full(connection)                        # Create VCNL4200 Full driver, (connection)
                                                         # checks ID 0x1058, powers on ALS and PS

print(hex(sensor.device_id()))                           # Read the ID register, () → int
                                                         # 0x1058 for the VCNL4200
print(sensor.read_proximity())                           # Read proximity, () → int counts
                                                         # PS_DATA; larger = closer
print(sensor.read_lux())                                 # Read ambient light, () → float lux
                                                         # ALS_DATA × sensitivity of the integration time
print(sensor.read_als())                                 # Read raw ALS, () → int counts
                                                         # ALS_DATA, 0–65535
print(sensor.read_white())                               # Read raw white channel, () → int counts
                                                         # WHITE_DATA, 0–65535

sensor.set_als_integration_time(100)                     # ALS integration time, (milliseconds 50/100/200/400) → None
                                                         # 100 ms = 0.012 lx/count, 786 lx range
print(sensor.get_als_integration_time())                 # ALS integration time, () → int ms
                                                         # read back from ALS_CONF
sensor.set_als_persistence(2)                            # ALS persistence, (count 1/2/4/8) → None
                                                         # consecutive results outside the window
sensor.set_als_interrupt_channel(False)                  # ALS interrupt channel, (white) → None
                                                         # False = ALS channel, True = white channel
sensor.set_als_thresholds(1000, 20000)                   # ALS window, (low, high counts 0–65535) → None
                                                         # counts = lux / sensitivity
print(sensor.get_als_thresholds())                       # ALS window, () → (low, high)
                                                         # ALS_THDL, ALS_THDH
sensor.als_disable()                                     # ALS off, () → None
                                                         # ALS_SD = 1
sensor.als_enable()                                      # ALS on, () → None
                                                         # ALS_SD = 0; next result after one integration

sensor.set_ps_resolution(16)                             # PS resolution, (bits 12/16) → None
                                                         # set before the thresholds
sensor.set_ps_duty(160)                                  # IRED duty, (ratio 160/320/640/1280) → None
                                                         # on/off ratio 1/160
sensor.set_ps_integration_time(2)                        # PS integration time, (t 1/1.5/2/4/8/9) → None
                                                         # in units of T
sensor.set_ps_persistence(2)                             # PS persistence, (count 1–4) → None
                                                         # consecutive hits for an interrupt
sensor.set_ps_multi_pulse(2)                             # Multi-pulse, (count 1/2/4/8) → None
                                                         # IRED pulses per measurement
sensor.set_led_current(100)                              # IRED current, (milliamperes 50–200) → None
                                                         # 50, 75, 100, 120, 140, 160, 180 or 200 mA
sensor.set_ps_thresholds(1000, 3000)                     # PS window, (low away, high close) → None
                                                         # 0–4095 at 12 bit
print(sensor.get_ps_thresholds())                        # PS window, () → (low, high)
                                                         # PS_THDL, PS_THDH
sensor.set_ps_cancellation(0)                            # Cancellation, (level 0–65535) → None
                                                         # subtracted from every PS result
sensor.set_ps_sunlight(True)                             # Sunlight, (cancel, double_immunity=False, capability_1_5x=False, output_ff=False) → None
                                                         # PS_SC_EN; the flags set PS_SC_ADV, PS_SP and PS_SPO
sensor.set_ps_smart_persistence(True)                    # Smart persistence, (on) → None
                                                         # faster response with persistence > 1
sensor.ps_disable()                                      # PS off, () → None
                                                         # PS_SD = 1
sensor.ps_enable()                                       # PS on, () → None
                                                         # PS_SD = 0

sensor.set_ps_active_force(True)                         # Active-force mode, (on) → None
                                                         # PS measures only on trigger
print(sensor.trigger_ps())                               # One PS measurement, () → int counts
                                                         # writes PS_TRIG, waits, reads PS_DATA
sensor.set_ps_active_force(False)
sensor.set_ps_logic_output(True)                         # Logic-output mode, (on) → None
                                                         # INT low while close, high once away
time.sleep(1)
sensor.set_ps_logic_output(False)

print(sensor.status())                                   # Interrupt flags, () → int
                                                         # INT_FLAG high byte; reading clears it
sensor.enable_interrupt(SOURCE_ALS_HIGH | SOURCE_PS_CLOSE)  # Enable sources, (source) → None
                                                         # ALS_INT_EN covers both ALS sources
print(sensor.poll_interrupt())                           # Pending flags, () → int
                                                         # reads and clears INT_FLAG
sensor.on_interrupt(lambda f: print('interrupt', hex(f)))  # Subscribe, (callback(flags), int_pin=None) → None
                                                         # falling edge on INT, or poll every 100 ms
time.sleep(10)
sensor.off_interrupt()                                   # Unsubscribe, () → None
sensor.disable_interrupt(SOURCE_ALS_HIGH | SOURCE_ALS_LOW | SOURCE_PS_CLOSE | SOURCE_PS_AWAY)  # Disable sources, (source) → None
                                                         # clears ALS_INT_EN and PS_INT
