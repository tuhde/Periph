from periph.connection.i2c_auto import I2CConnection
from periph.chips.light.veml6070 import VEML6070Full
import time

RSET_KOHM = 300                                                          # resistor on the RSET pin of the board

connection = I2CConnection(0x38)                                         # Create I²C connection, (addr=0x38) → Connection
connection_msb = I2CConnection(0x39)                                     # Create I²C connection, (addr=0x39) → Connection
ara = I2CConnection(0x18)                                                # Create I²C connection, (addr=0x18) → Connection
sensor = VEML6070Full(connection, connection_msb, ara)                   # Create VEML6070 driver, (connection, connection_msb, ara_connection) → None
sensor.init()                                                            # Clear ACK, start at 1T, () → None

# --- UVA monitor ---------------------------------------------------------
# Refresh time for the configured RSET
period = sensor.refresh_time(RSET_KOHM)                                  # Refresh time, (rset_kohm) → float s
print('refresh time %.1f ms at RSET %d kOhm' % (period * 1000, RSET_KOHM))

# UVA steps and irradiance every refresh period for 20 s
end = time.time() + 20
while time.time() < end:
    time.sleep(period)
    steps = sensor.read_uva()                                            # Read UVA, () → int steps
    print('%5d steps  %.3f W/m2' % (steps, steps * 0.05 * 100 / (period * 1000)))
time.sleep(period)
print('irradiance %.3f W/m2' % sensor.read_irradiance(RSET_KOHM))        # Read irradiance, (rset_kohm) → float W/m²

# Step through the integration times: the count scales with the time
for factor in (0.5, 1, 2, 4):
    sensor.set_integration_time(factor)                                  # Set integration time, (factor) → None
    time.sleep(2 * sensor.refresh_time(RSET_KOHM))                       # discard the sample in progress
    print('IT %.1fT (cmd 0x%02X): %d steps' % (
        sensor.get_integration_time(), sensor.command(), sensor.read_uva()))
sensor.set_integration_time(1)

# Shutdown and wake
sensor.shutdown()                                                        # Enter shutdown, () → None
print('shut down, cmd 0x%02X' % sensor.command())                       # Last command byte, () → int
time.sleep(1)
sensor.wake()                                                            # Leave shutdown, () → None
time.sleep(period)
print('awake: %d steps' % sensor.read_uva())

# ACK output at 102 steps: hold a UV source near the sensor
sensor.set_ack(True, 145)                                                # Configure ACK, (enabled, threshold_steps) → None
sensor.enable_interrupt(102)                                             # Enable ACK, (threshold_steps=102) → None
for _ in range(20):                                                      # 10 s of explicit ARA reads
    time.sleep(0.5)
    print('%5d steps  ARA %d' % (sensor.read_uva(), sensor.poll_interrupt()))  # Read the ARA, () → int
sensor.on_interrupt(lambda status: print('  ACK callback', status))      # Subscribe, (callback) → None
time.sleep(10)                                                           # 10 s of callbacks
sensor.off_interrupt()                                                   # Unsubscribe, () → None
sensor.disable_interrupt()                                               # Disable ACK, () → None
