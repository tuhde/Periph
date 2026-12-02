//! Complete example for the SGP40 — every Full-driver method once.

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::gas::Sgp40Full;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x59);

    let bus = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    #[allow(unused_mut)]
    let mut delay = Delay;
    #[allow(unused_macros)]
    macro_rules! sleep_ms { ($n:expr) => { std::thread::sleep(std::time::Duration::from_millis($n)) }; }

    // Create SGP40 driver, (i2c, delay, addr=0x59) → Sgp40Full
    let mut chip = Sgp40Full::new(bus, delay, addr);
    // The sensor has the fixed address 0x59 (no ID register; the serial number is the presence check).
    // Read serial number, () → Result<()>
    chip.init().expect("init");
    // No measurement is started; the hotplate starts with the first read.

    // Serial number, () → Result<u64>
    println!("serial {:012x}", chip.serial_number().expect("serial_number"));
    // Command 0x3682, three CRC-checked words.
    // Self-test, () → Result<bool>
    println!("self-test passed: {}", chip.self_test().expect("self_test"));
    // Command 0x280E, 320 ms; true if the result byte is 0xD4.
    // Measure VOC signal, () → Result<Measurement {voc_raw, voc_index}>
    println!("{:?}", chip.read().expect("read"));
    // Command 0x260F with the stored compensation (default 50 %RH / 25 °C), waits 30 ms; call once per second.
    // Raw signal, () → Result<u16> ticks
    println!("raw {}", chip.read_raw().expect("read_raw"));
    // One SRAW_VOC measurement; the Gas Index Algorithm is not advanced.
    // Raw signal with live compensation, (humidity_rh, temperature_c) → Result<u16> ticks
    println!("raw {}", chip.read_raw_compensated(45.0, 22.5).expect("read_raw_compensated"));
    // Humidity and temperature are converted to ticks with CRC.
    // VOC Index, () → Result<i32>
    println!("index {}", chip.read_voc_index().expect("read_voc_index"));
    // One raw measurement followed by the Gas Index Algorithm; 0 during the initial blackout.
    // VOC Index with live compensation, (humidity_rh, temperature_c) → Result<i32>
    println!("index {}", chip.read_voc_index_compensated(45.0, 22.5).expect("read_voc_index_compensated"));
    // Store compensation, (humidity_rh, temperature_c) → ()
    chip.set_compensation(45.0, 22.5);
    // Used by later read / read_raw / read_voc_index calls.
    // Default compensation, () → ()
    chip.clear_compensation();
    // Reset the algorithm, () → ()
    chip.reset_algorithm();
    // Drops the learned baseline; the 45 s blackout restarts.
    // Heater off, () → Result<()>
    chip.heater_off().expect("heater_off");
    // Command 0x3615; the next measurement restarts the hotplate (allow warm-up).
    // Raw read, (command) → Result<u16>
    println!("serial word 0: 0x{:04x}", chip.read_word(0x3682).expect("read_word"));
    // Writes the command, waits 30 ms, reads one CRC-checked word.
    // Raw write, (command, data) → Result<()>
    chip.write_command(0x260F, &[0x80, 0x00, 0x66, 0x66]).expect("write_command");
    // The driver appends a CRC to every parameter word.
    // General-call soft reset, () → Result<()>
    // chip.soft_reset().expect("soft_reset");
    // Resets every general-call device on the bus and clears the algorithm; dedicated buses only.
}
