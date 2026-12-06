from periph.connection.i2c_auto import I2CConnection
from periph.chips.memory._47xxx import EERAM47XXXFull
import struct
import time

connection = I2CConnection(0x50, reg_bytes=2)                                         # Create SRAM connection, (addr=0x50, reg_bytes=2) → Connection
control = I2CConnection(0x18, reg_bytes=1)                                            # Create control connection, (addr=0x18, reg_bytes=1) → Connection
ram = EERAM47XXXFull(connection, 2048, control)                                       # Create 47XXX driver, (connection, size=512, control_connection) → None
                                                                                      # size 2048 = 47L16/47C16; the logger below needs it

# --- Power-fail-safe boot counter ---
# A 4-byte big-endian counter at 0x000. With Auto-Store enabled and a VCAP
# capacitor fitted it survives every power cut.
counter = struct.unpack('>I', ram.read(0x0000, 4))[0] + 1                             # Sequential read, (address, length) → bytes
ram.write(0x0000, struct.pack('>I', counter))                                         # Sequential write, (address, data) → None
print('Boot count:', counter)

# --- STATUS ---
ram.set_auto_store(True)                                                              # Enable/disable Auto-Store, (enable) → None
print('AM=%d ASE=%d BP=%d EVENT=%d' % (ram.array_modified(),                          # Array modified, () → bool
                                       ram.auto_store_enabled(),                      # Auto-Store enabled, () → bool
                                       ram.block_protect(),                           # Get block-protect bits, () → int
                                       ram.event()))                                  # Hardware Store seen on HS, () → bool

# --- Logger: 100 records of 16 bytes, back-to-back with no delays ---
# SRAM has no write cycle, so the records go in at full bus speed.
LOG_BASE = 0x0010
RECORD = 16
COUNT = 100
t0 = time.time()
for i in range(COUNT):
    ram.write(LOG_BASE + i * RECORD, struct.pack('>II8x', i, counter))               # Sequential write, (address, data) → None
dt = time.time() - t0
print('Logged %d bytes in %.3f s = %d B/s' % (COUNT * RECORD, dt, int(COUNT * RECORD / max(dt, 1e-6))))

# --- Store, scramble, Recall ---
ram.write(0x0000, struct.pack('>I', counter))                                         # Sequential write, (address, data) → None
ram.store()                                                                           # Software Store SRAM → EEPROM, () → None
ram.write(0x0000, b'\xFF\xFF\xFF\xFF')                                                # Sequential write, (address, data) → None
ram.recall()                                                                          # Software Recall EEPROM → SRAM, () → None
print('Counter survived recall:', struct.unpack('>I', ram.read(0x0000, 4))[0] == counter)

# --- Block protect: upper 1/64 (0x7E0-0x7FF on a 2048-byte part) ---
ram.write_byte(ram.size() - 1, 0x55)                                                  # Write a single byte, (address, value) → None
ram.set_block_protect(1)                                                              # Set block-protect bits, (bp 0–7) → None
try:
    ram.write_byte(ram.size() - 1, 0xAA)                                              # Write a single byte, (address, value) → None
    print('Protected write was accepted (unexpected)')
except OSError:
    print('Protected write NACKed as expected')
print('Byte unchanged:', ram.read_byte(ram.size() - 1) == 0x55)                       # Read a single byte, (address) → int
ram.set_block_protect(0)                                                              # Set block-protect bits, (bp 0–7) → None
ram.clear_event()                                                                     # Clear the EVENT flag, () → None
ram.fill(LOG_BASE, COUNT * RECORD, 0)                                                 # Fill a range, (address, length, value=0) → None
