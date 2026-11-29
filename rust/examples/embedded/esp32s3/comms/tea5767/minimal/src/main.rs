#![no_std]
#![no_main]

use esp_backtrace as _;
use esp_bootloader_esp_idf::esp_app_desc;
use esp_hal::delay::Delay;
use esp_hal::i2c::master::{Config, I2c};
use esp_println::println;
use periph::chips::comms::TEA5767Minimal;

esp_app_desc!();

const ADDR: u8 = 0x60;

#[esp_hal::main]
fn main() -> ! {
    let peripherals = esp_hal::init(esp_hal::Config::default());

    let dev = I2c::new(peripherals.I2C0, Config::default())
        .unwrap()
        .with_sda(peripherals.GPIO1)
        .with_scl(peripherals.GPIO2);
    let delay = Delay::new();
    let mut fm = TEA5767Minimal::new(dev, delay, ADDR, 100.0).expect("init TEA5767");   // Create TEA5767 driver, (i2c, delay, addr, frequency_mhz=100.0 MHz)

    loop {
        match fm.seek(true).expect("seek") {                   // Seek next station, (up=true) → Option<f32> MHz
            Some(freq) => println!("{:.2} MHz", freq),
            None => fm.set_frequency(87.5).expect("tune"),     // Tune to frequency, (frequency_mhz MHz)
        }
        delay.delay_millis(3000);
    }
}
