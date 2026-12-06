#![no_std]
#![no_main]

use esp_backtrace as _;
use esp_bootloader_esp_idf::esp_app_desc;
use esp_hal::delay::Delay;
use esp_hal::i2c::master::{Config, I2c};
use esp_println::println;
use periph::chips::memory::Eeram47xxxFull;

esp_app_desc!();

const ADDR: u8 = 0x50;

#[esp_hal::main]
fn main() -> ! {
    let peripherals = esp_hal::init(esp_hal::Config::default());

    let i2c = I2c::new(peripherals.I2C0, Config::default())
        .unwrap()
        .with_sda(peripherals.GPIO1)
        .with_scl(peripherals.GPIO2);
    let mut delay = Delay::new();

    let mut chip = Eeram47xxxFull::new(i2c, ADDR, 2048);                                        // Create 47XXX driver, (i2c, addr=0x50, size=512) → Self

    // --- Power-fail-safe boot counter ---
    // A 4-byte big-endian counter at 0x000. With Auto-Store enabled and a VCAP
    // capacitor fitted it survives every power cut.
    let mut raw = [0u8; 4];
    chip.read(0x0000, &mut raw).expect("read");                                                   // Sequential read, (address, buf) → Result<()>
    let counter = u32::from_be_bytes(raw).wrapping_add(1);
    chip.write(0x0000, &counter.to_be_bytes()).expect("write");                                   // Sequential write, (address, data) → Result<()>
    println!("Boot count: {}", counter);

    // --- STATUS ---
    chip.set_auto_store(true, &mut delay).expect("set_auto_store");                               // Enable/disable Auto-Store, (enable, delay) → Result<()>
    println!(
        "AM={} ASE={} BP={} EVENT={}",
        chip.array_modified().expect("am"),                                                       // Array modified, () → Result<bool>
        chip.auto_store_enabled().expect("ase"),                                                  // Auto-Store enabled, () → Result<bool>
        chip.block_protect().expect("bp"),                                                        // Get block-protect bits, () → Result<u8>
        chip.event().expect("event"),                                                             // Hardware Store seen on HS, () → Result<bool>
    );

    // --- Logger: 100 records of 16 bytes, back-to-back with no delays ---
    // SRAM has no write cycle, so the records go in at full bus speed.
    const LOG_BASE: u16 = 0x0010;
    const RECORD: usize = 16;
    const COUNT: u32 = 100;
    let t0 = esp_hal::time::Instant::now();
    for i in 0..COUNT {
        let mut rec = [0u8; RECORD];
        rec[..4].copy_from_slice(&i.to_be_bytes());
        rec[4..8].copy_from_slice(&counter.to_be_bytes());
        chip.write(LOG_BASE + i as u16 * RECORD as u16, &rec).expect("write");                    // Sequential write, (address, data) → Result<()>
    }
    let us = t0.elapsed().as_micros().max(1) as u64;
    println!("Logged {} bytes in {} us = {} B/s", COUNT as usize * RECORD, us, COUNT as u64 * RECORD as u64 * 1_000_000 / us);

    // --- Store, scramble, Recall ---
    chip.write(0x0000, &counter.to_be_bytes()).expect("write");                                   // Sequential write, (address, data) → Result<()>
    chip.store(&mut delay).expect("store");                                                       // Software Store SRAM → EEPROM, (delay) → Result<()>
    chip.write(0x0000, &[0xFF; 4]).expect("write");                                               // Sequential write, (address, data) → Result<()>
    chip.recall(&mut delay).expect("recall");                                                     // Software Recall EEPROM → SRAM, (delay) → Result<()>
    chip.read(0x0000, &mut raw).expect("read");
    println!("Counter survived recall: {}", u32::from_be_bytes(raw) == counter);

    // --- Block protect: upper 1/64 (0x7E0-0x7FF on a 2048-byte part) ---
    let last = (chip.size() - 1) as u16;                                                          // Get array size, () → usize
    chip.write_byte(last, 0x55).expect("write_byte");                                             // Write a single byte, (address, value) → Result<()>
    chip.set_block_protect(1, &mut delay).expect("set_block_protect");                            // Set block-protect bits, (bp 0–7, delay) → Result<()>
    println!("Protected write NACKed: {}", chip.write_byte(last, 0xAA).is_err());                  // Write a single byte, (address, value) → Result<()>
    println!("Byte unchanged: {}", chip.read_byte(last).expect("read_byte") == 0x55);             // Read a single byte, (address) → Result<u8>
    chip.set_block_protect(0, &mut delay).expect("set_block_protect");                            // Set block-protect bits, (bp 0–7, delay) → Result<()>
    chip.clear_event(&mut delay).expect("clear_event");                                           // Clear the EVENT flag, (delay) → Result<()>
    chip.fill(LOG_BASE, COUNT as usize * RECORD, 0).expect("fill");                               // Fill a range, (address, length, value) → Result<()>

    loop {}
}
