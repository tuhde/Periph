from periph.connection.i2c_auto import I2CConnection
from periph.chips.light.veml6070 import VEML6070Full
import time

connection = I2CConnection(0x38)                                         # Create I²C connection, (addr=0x38) → Connection
connection_msb = I2CConnection(0x39)                                     # Create I²C connection, (addr=0x39) → Connection
ara = I2CConnection(0x18)                                                # Create I²C connection, (addr=0x18) → Connection
sensor = VEML6070Full(connection, connection_msb, ara)                   # Create VEML6070 driver, (connection, connection_msb, ara_connection=None) → None
                                                                         # ara_connection is only needed by poll_interrupt()
sensor.init()                                                            # Clear ACK, start at 1T, () → None
                                                                         # writes command 0x06

print(sensor.refresh_time(300))                                          # Refresh time, (rset_kohm=300) → float s
                                                                         # RSET / 2.4 ms x IT factor
time.sleep(0.2)
print(sensor.read_uva())                                                 # Read UVA, () → int steps
                                                                         # MSB from 0x39, then LSB from 0x38
print(sensor.read_irradiance(300))                                       # Read irradiance, (rset_kohm=300) → float W/m²
                                                                         # 0.05 W/m² per step at 100 ms refresh

sensor.set_integration_time(2)                                           # Set integration time, (factor 0.5|1|2|4) → None
print(sensor.get_integration_time())                                     # Get integration time, () → float
                                                                         # from the shadow command (no read-back)
print(hex(sensor.command()))                                             # Last command byte, () → int
                                                                         # 0x0A at 2T

sensor.shutdown()                                                        # Enter shutdown, () → None
                                                                         # 1 µA, SD = 1
sensor.wake()                                                            # Leave shutdown, () → None
                                                                         # wait one refresh time before reading

sensor.set_ack(True, 145)                                                # Configure ACK, (enabled, threshold_steps=102) → None
                                                                         # threshold 102 or 145 steps
sensor.set_ack(False)

sensor.on_interrupt(lambda status: print('ACK', status))                 # Subscribe, (callback, int_pin=None) → None
                                                                         # ACK pin edge, or 5 ms ARA polling on Linux
sensor.enable_interrupt(102)                                             # Enable ACK, (threshold_steps=102) → None
print(sensor.poll_interrupt())                                           # Read the ARA, () → int
                                                                         # 1 if the sensor was alerting; releases ACK
sensor.disable_interrupt()                                               # Disable ACK, () → None
sensor.off_interrupt()                                                   # Unsubscribe, () → None
