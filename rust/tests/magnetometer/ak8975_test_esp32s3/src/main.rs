//! AK8975 hardware-in-loop test for ESP32-S3.
//! Wiring: GPIO1 -> SDA, GPIO2 -> SCL; address 0x0C.
#![no_std]
#![no_main]

use esp_backtrace as _;
use esp_bootloader_esp_idf::esp_app_desc;
use embedded_hal::delay::DelayNs;
use esp_hal::delay::Delay;
use esp_hal::i2c::master::{Config, I2c};
use esp_hal::main;
use esp_hal::time::Rate;
use periph::chips::magnetometer::ak8975;
use periph::chips::magnetometer::Ak8975Full;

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
    let mut chip = Ak8975Full::new(i2c, Delay::new(), ak8975::ADDRESS);

    esp_println::println!("AK8975 test started");

    let mut passed = 0i32;
    let mut failed = 0i32;

    macro_rules! check_true {
        ($cond:expr, $label:expr) => {
            if $cond { esp_println::println!("PASS {}", $label); passed += 1; }
            else      { esp_println::println!("FAIL {}", $label); failed += 1; }
        };
    }

    chip.init().expect("init");
    check_true!(chip.who_am_i().map(|v| v == 0x48).unwrap_or(false), "who_am_i");
    let asa = chip.read_sensitivity();
    check_true!(asa.0 > 0 && asa.1 > 0 && asa.2 > 0, "sensitivity");
    let field = chip.read_field().ok();
    check_true!(field.map(|(x, y, z)| x.abs() < 1300.0 && y.abs() < 1300.0 && z.abs() < 1300.0).unwrap_or(false), "read_field");
    check_true!(field.map(|(x, y, z)| { let m2 = x * x + y * y + z * z; m2 > 25.0 && m2 < 40000.0 }).unwrap_or(false), "field_magnitude");
    check_true!(chip.read_raw().map(|(x, _, _)| (-4096..=4095).contains(&x)).unwrap_or(false), "read_raw");
    check_true!(chip.heading(0.0).map(|h| (0.0..360.0).contains(&h)).unwrap_or(false), "heading");
    check_true!(chip.self_test().map(|(p, _)| p).unwrap_or(false), "self_test");
    chip.set_offset(1.0, 2.0, 3.0);
    check_true!(chip.get_offset() == (1.0, 2.0, 3.0), "offset");
    chip.set_offset(0.0, 0.0, 0.0);
    let _ = chip.read_status();
    check_true!(chip.read_status().map(|(d, _, _)| !d).unwrap_or(false), "status_cleared");
    check_true!(chip.power_down().is_ok(), "power_down");
    sleep_ms!(10);

    esp_println::println!("===DONE: {} passed, {} failed===", passed, failed);
    loop {
        sleep_ms!(1000);
    }
}
