//! Complete example for the SPS30 — call every method of the Full driver once.

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::gas::Sps30Full;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x69);

    let bus = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    #[allow(unused_mut)]
    let mut delay = Delay;
    #[allow(unused_macros)]
    macro_rules! sleep_ms { ($n:expr) => { std::thread::sleep(std::time::Duration::from_millis($n)) }; }

    // Create SPS30 driver, (i2c, delay, addr=0x69) → Sps30Full
    let mut chip = Sps30Full::new(bus, delay, addr);
    // The module has the fixed address 0x69; SEL must be tied to GND before power-up.
    chip.init().expect("init"); // Read article code, start measurement, () → Result<()>
    // Article code as presence check, then Start Measurement (0x0010); the fan starts.

    println!("{}", chip.article_code().expect("article").as_str()); // Article code, () → Result<DeviceString>
    // Pointer 0xD025, up to 32 ASCII characters, CRC-checked.
    println!("{}", chip.serial_number().expect("serial").as_str()); // Serial number, () → Result<DeviceString>
    // Pointer 0xD033, up to 32 ASCII characters.
    println!("{:?}", chip.data_ready()); // Data-ready flag, () → Result<bool>
    // Pointer 0x0202; set once per second in measurement mode.
    println!("{:?}", chip.read()); // Mass concentrations, () → Result<Mass> µg/m³
    // Polls the data-ready flag every 100 ms (up to 4 s), then reads 0x0300.
    println!("{:?}", chip.read_all()); // All ten values, () → Result<Measurement> µg/m³, 1/cm³, µm
    // Mass concentrations, number concentrations and the typical particle size.
    println!("{:?}", chip.read_number_concentration()); // Number concentrations, () → Result<NumberConcentration> 1/cm³
    // Cumulative bins from 0.3 µm up to 0.5, 1.0, 2.5, 4.0 and 10 µm.
    println!("{:?}", chip.get_cleaning_interval()); // Auto-cleaning interval, () → Result<u32> s
    // Pointer 0x8004; default 604800 s (7 days), 0 = disabled.
    chip.set_cleaning_interval(604_800).expect("interval"); // Set auto-cleaning interval, (seconds) → Result<()>
    // Stored permanently in non-volatile memory; call rarely.
    chip.start_fan_cleaning().expect("cleaning"); // Manual fan cleaning, () → Result<()>
    // Pointer 0x5607, measurement mode only; blocks for the 10 s cleaning.
    println!("{:02X?}", chip.read_word(0x0202)); // Raw read, (pointer) → Result<[u8; 2]>
    // Sets the pointer and reads one CRC-checked word.
    chip.write_command(0x0104, &[]).expect("raw write"); // Raw write, (pointer, data) → Result<()>
    // Pointer plus data words; the driver appends a CRC to every word (here: Stop Measurement).
    chip.start().expect("start"); // Start measurement, () → Result<()>
    // Pointer 0x0010 with argument 0x03 0x00; the fan starts.
    chip.stop().expect("stop"); // Stop measurement, () → Result<()>
    // Pointer 0x0104; back to Idle mode (fan off, < 8 mA).
    chip.reset().expect("reset"); // Software reset, () → Result<()>
    // Pointer 0xD304, waits 100 ms; the module comes back in Idle mode.
}
