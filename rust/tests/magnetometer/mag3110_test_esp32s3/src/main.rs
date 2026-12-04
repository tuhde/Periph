//! MAG3110 hardware-in-loop test for ESP32-S3.
//! Wiring: GPIO1 -> SDA, GPIO2 -> SCL; address 0x0E.
#![no_std]
#![no_main]

use esp_backtrace as _;
use esp_bootloader_esp_idf::esp_app_desc;
use embedded_hal::delay::DelayNs;
use esp_hal::delay::Delay;
use esp_hal::i2c::master::{Config, I2c};
use esp_hal::main;
use esp_hal::time::Rate;
use periph::chips::magnetometer::mag3110;
use periph::chips::magnetometer::Mag3110Full;

esp_app_desc!();

#[main]
fn main() -> ! {
    let peripherals = esp_hal::init(esp_hal::Config::default());

    let i2c = I2c::new(peripherals.I2C0, Config::default().with_frequency(Rate::from_khz(100)))
        .unwrap()
        .with_sda(peripherals.GPIO1)
        .with_scl(peripherals.GPIO2);
    let mut delay = Delay::new();
    macro_rules! sleep_ms { ($n:expr) => { delay.delay_ms($n) }; }
    let mut chip = Mag3110Full::new(i2c, Delay::new(), mag3110::ADDRESS);

    esp_println::println!("MAG3110 test started");

    let mut passed = 0i32;
    let mut failed = 0i32;

    macro_rules! check_true {
        ($cond:expr, $label:expr) => {
            if $cond { esp_println::println!("PASS {}", $label); passed += 1; }
            else      { esp_println::println!("FAIL {}", $label); failed += 1; }
        };
    }

    chip.init().expect("init");
    check_true!(chip.who_am_i().map(|v| v == 0xC4).unwrap_or(false), "who_am_i");
    let field = chip.read_field().ok();
    check_true!(field.map(|(x, y, z)| x.abs() <= 1000.0 && y.abs() <= 1000.0 && z.abs() <= 1000.0).unwrap_or(false), "read_field");
    check_true!(field.map(|(x, y, z)| { let m2 = x * x + y * y + z * z; m2 > 25.0 && m2 < 40000.0 }).unwrap_or(false), "field_magnitude");
    check_true!(chip.read_raw().is_ok(), "read_raw");
    check_true!(chip.heading().map(|h| (0.0..360.0).contains(&h)).unwrap_or(false), "heading");
    check_true!(chip.read_temperature().map(|t| (-40.0..=125.0).contains(&t)).unwrap_or(false), "temperature");
    check_true!(chip.set_rate(10.0, 32).is_ok() && chip.get_rate().map(|(o, s)| (o - 10.0).abs() < 0.01 && s == 32).unwrap_or(false), "rate");
    check_true!(chip.read_field().is_ok(), "rate_read");
    check_true!(chip.set_rate(10.0, 48).is_err(), "rate_invalid");
    let _ = chip.set_rate(80.0, 16);
    check_true!(chip.set_offsets(100, -200, 300).is_ok() && chip.get_offsets().map(|o| o == (100, -200, 300)).unwrap_or(false), "offsets");
    let _ = chip.set_offsets(0, 0, 0);
    check_true!(chip.set_raw_mode(true).is_ok() && chip.read_field().is_ok(), "raw_mode");
    let _ = chip.set_raw_mode(false);
    check_true!(chip.set_fast_read(true).is_ok() && chip.read_raw().map(|(x, y, z)| x % 256 == 0 && y % 256 == 0 && z % 256 == 0).unwrap_or(false), "fast_read");
    let _ = chip.set_fast_read(false);
    check_true!(chip.trigger().is_ok() && chip.read_status().map(|s| s & 0x08 == 0).unwrap_or(false), "trigger");
    check_true!(chip.active().is_ok(), "active");
    check_true!(chip.sensor_reset().is_ok(), "sensor_reset");
    check_true!(chip.poll_interrupt().is_ok(), "poll_interrupt");
    sleep_ms!(10);

    esp_println::println!("===DONE: {} passed, {} failed===", passed, failed);
    loop {
        sleep_ms!(1000);
    }
}
