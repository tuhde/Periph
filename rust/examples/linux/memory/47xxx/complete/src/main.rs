use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::memory::Eeram47xxxFull;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x50);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut chip = Eeram47xxxFull::new(dev, addr, 512);                                        // Create 47XXX driver, (i2c, addr=0x50, size=512) → Self
    let mut delay = Delay;

    println!("Size: {} bytes", chip.size());                                                      // Get array size, () → usize
    chip.set_max_chunk(16);                                                                       // Set max bytes per bus transaction, (value=30) → ()
    println!("max_chunk: {}", chip.max_chunk());                                                  // Get max bytes per bus transaction, () → usize

    chip.write_byte(0x0010, 0xA5).expect("write_byte");                                           // Write a single byte, (address 0–size-1, value 0–255) → Result<()>
                                                                                                  // no write cycle, no polling
    println!("Byte: {:#04x}", chip.read_byte(0x0010).expect("read_byte"));                        // Read a single byte, (address 0–size-1) → Result<u8>

    let block: Vec<u8> = (0..40).collect();
    chip.write(0x0100, &block).expect("write");                                                   // Sequential write, (address, data) → Result<()>
                                                                                                  // split into max_chunk-byte transactions
    let mut back = [0u8; 40];
    chip.read(0x0100, &mut back).expect("read");                                                  // Sequential read, (address, buf) → Result<()>
    println!("Block: {:02x?}", &back[..8]);
    chip.fill(0x0100, 40, 0xFF).expect("fill");                                                   // Fill a range, (address, length, value) → Result<()>
    chip.read(0x0100, &mut back).expect("read");
    println!("After fill: {:02x?}", &back[..8]);

    println!("STATUS: {:#04x}", chip.read_status().expect("status"));                            // Read the STATUS register, () → Result<u8>
    println!("AM: {}", chip.array_modified().expect("am"));                                       // Array modified since last Store/Recall, () → Result<bool>
    println!("ASE: {}", chip.auto_store_enabled().expect("ase"));                                 // Auto-Store enabled, () → Result<bool>
    chip.set_auto_store(true, &mut delay).expect("set_auto_store");                               // Enable/disable Auto-Store, (enable, delay) → Result<()>
                                                                                                  // non-volatile; waits TWC (1 ms)
    println!("EVENT: {}", chip.event().expect("event"));                                          // Hardware Store seen on HS, () → Result<bool>
    chip.clear_event(&mut delay).expect("clear_event");                                           // Clear the EVENT flag, (delay) → Result<()>
    println!("BP: {}", chip.block_protect().expect("bp"));                                        // Get block-protect bits, () → Result<u8>
    chip.set_block_protect(0, &mut delay).expect("set_block_protect");                            // Set block-protect bits, (bp 0–7, delay) → Result<()>
                                                                                                  // 1 = upper 1/64 … 7 = whole array

    chip.store(&mut delay).expect("store");                                                       // Software Store SRAM → EEPROM, (delay) → Result<()>
                                                                                                  // waits TSTORE (8 ms / 25 ms)
    chip.recall(&mut delay).expect("recall");                                                     // Software Recall EEPROM → SRAM, (delay) → Result<()>
                                                                                                  // waits TRECALL (2 ms / 5 ms)
    chip.read(0x0100, &mut back).expect("read");
    println!("Recalled: {:02x?}", &back[..8]);
}
