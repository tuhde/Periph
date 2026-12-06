from periph.connection.i2c_auto import I2CConnection
from periph.chips.memory._47xxx import EERAM47XXXFull

connection = I2CConnection(0x50, reg_bytes=2)                                         # Create SRAM connection, (addr=0x50, reg_bytes=2) → Connection
control = I2CConnection(0x18, reg_bytes=1)                                            # Create control connection, (addr=0x18, reg_bytes=1) → Connection
ram = EERAM47XXXFull(connection, 512, control)                                        # Create 47XXX driver, (connection, size=512, control_connection) → None

print('Size:', ram.size(), 'bytes')                                                   # Get array size, () → int
ram.max_chunk = 16                                                                    # Set max bytes per bus transaction, (max_chunk=30) → None
print('max_chunk:', ram.max_chunk)                                                    # Get max bytes per bus transaction, () → int

ram.write_byte(0x0010, 0xA5)                                                          # Write a single byte, (address 0–size-1, value 0–255) → None
                                                                                      # no write cycle, no polling
print('Byte:', hex(ram.read_byte(0x0010)))                                            # Read a single byte, (address 0–size-1) → int

ram.write(0x0100, bytes(range(40)))                                                   # Sequential write, (address, data) → None
                                                                                      # split into max_chunk-byte transactions
print('Block:', ram.read(0x0100, 40).hex())                                           # Sequential read, (address, length) → bytes
ram.fill(0x0100, 40, 0xFF)                                                            # Fill a range, (address, length, value=0) → None
print('After fill:', ram.read(0x0100, 8).hex())

print('STATUS:', hex(ram.read_status()))                                              # Read the STATUS register, () → int
print('AM:', ram.array_modified())                                                    # Array modified since last Store/Recall, () → bool
print('ASE:', ram.auto_store_enabled())                                               # Auto-Store enabled, () → bool
ram.set_auto_store(True)                                                              # Enable/disable Auto-Store, (enable) → None
                                                                                      # non-volatile; waits TWC (1 ms)
print('EVENT:', ram.event())                                                          # Hardware Store seen on HS, () → bool
ram.clear_event()                                                                     # Clear the EVENT flag, () → None
print('BP:', ram.block_protect())                                                     # Get block-protect bits, () → int
ram.set_block_protect(0)                                                              # Set block-protect bits, (bp 0–7) → None
                                                                                      # 1 = upper 1/64 … 7 = whole array

ram.store()                                                                           # Software Store SRAM → EEPROM, () → None
                                                                                      # waits TSTORE (8 ms / 25 ms)
ram.recall()                                                                          # Software Recall EEPROM → SRAM, () → None
                                                                                      # waits TRECALL (2 ms / 5 ms)
print('Recalled:', ram.read(0x0100, 8).hex())
