//! Minimal example for the VEML6070 — measure the illuminance once per second. (ESP32-S3: SDA GPIO1, SCL GPIO2).
#![no_std]
#![no_main]

use esp_backtrace as _;
use esp_bootloader_esp_idf::esp_app_desc;
use embedded_hal::delay::DelayNs;
use esp_hal::delay::Delay;
use esp_hal::i2c::master::{Config, I2c};
use esp_println::println;
use periph::chips::light::VEML6070Minimal;

esp_app_desc!();

#[esp_hal::main]
fn main() -> ! {
    let peripherals = esp_hal::init(esp_hal::Config::default());

    let i2c = I2c::new(peripherals.I2C0, Config::default())
        .unwrap()
        .with_sda(peripherals.GPIO1)
        .with_scl(peripherals.GPIO2);
    #[allow(unused_mut)]
    let mut delay = Delay::new();
    #[allow(unused_macros)]
    macro_rules! sleep_ms { ($n:expr) => { delay.delay_ms($n) }; }

    // Create VEML6070 driver, (i2c) → VEML6070Minimal; uses addresses 0x38 and 0x39
    let mut chip = VEML6070Minimal::new(i2c);
    // Start at 1T, ACK off, () → Result<()>
    chip.init().expect("init");

    loop {
        sleep_ms!(200); // at least one refresh time (125 ms at RSET 300 kΩ)
        // Read UVA, () → Result<u16 steps>
        let steps = chip.read_uva().expect("read");
        println!("UVA {} steps", steps);
    }
}
