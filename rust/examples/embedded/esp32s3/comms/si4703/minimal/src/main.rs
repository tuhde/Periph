#![no_std]
#![no_main]

use embedded_hal::delay::DelayNs;
use esp_backtrace as _;
use esp_bootloader_esp_idf::esp_app_desc;
use esp_hal::delay::Delay;
use esp_hal::i2c::master::{Config, I2c};
use esp_println::println;
use periph::chips::comms::{Si4703Minimal};

esp_app_desc!();

#[esp_hal::main]
fn main() -> ! {
    let peripherals = esp_hal::init(esp_hal::Config::default());

    let i2c = I2c::new(peripherals.I2C0, Config::default())
        .unwrap()
        .with_sda(peripherals.GPIO1)
        .with_scl(peripherals.GPIO2);
    let mut delay = Delay::new();

    // The chip must have been reset into 2-wire mode since power-on (see si4703::reset_2wire).
    let mut fm = Si4703Minimal::new(i2c, Delay::new(), 100.0, 8, false).expect("init Si4703");   // Create Si4703 driver, (i2c, delay, frequency_mhz, volume, crystal_oscillator) → Result<Si4703Minimal>

    loop {
        if let Some(freq) = fm.seek(true).expect("seek") {    // Seek to next station, (up=true) → Option<f32> MHz
            println!("{} kHz", (freq * 1000.0) as u32);
        }
        delay.delay_ms(3000);
    }
}
