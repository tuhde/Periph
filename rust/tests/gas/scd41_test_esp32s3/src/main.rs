//! SCD41 hardware-in-loop test for ESP32-S3.
//! Wiring: GPIO1 -> SDA, GPIO2 -> SCL; address 0x62.
#![no_std]
#![no_main]

use esp_backtrace as _;
use esp_bootloader_esp_idf::esp_app_desc;
use embedded_hal::delay::DelayNs;
use esp_hal::delay::Delay;
use esp_hal::i2c::master::{Config, I2c};
use esp_hal::main;
use esp_hal::time::Rate;
use periph::chips::gas::scd41;
use periph::chips::gas::Scd41Full;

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
    let mut chip = Scd41Full::new(i2c, Delay::new(), scd41::ADDRESS);

    esp_println::println!("SCD41 test started");

    let mut passed = 0i32;
    let mut failed = 0i32;

    macro_rules! check_true {
        ($cond:expr, $label:expr) => {
            if $cond { esp_println::println!("PASS {}", $label); passed += 1; }
            else      { esp_println::println!("FAIL {}", $label); failed += 1; }
        };
    }

    chip.init().expect("init");
    check_true!(chip.serial_number().map(|v| v != 0 && v < (1u64 << 48)).unwrap_or(false), "serial_number");
    let r = chip.read();
    check_true!(r.is_ok(), "read");
    if let Ok(m) = r {
        check_true!(m.co2_ppm >= 0.0 && m.co2_ppm <= 40_000.0, "read_co2");
        check_true!(m.temperature_c >= -20.0 && m.temperature_c <= 60.0, "read_temperature");
        check_true!(m.humidity_rh >= 0.0 && m.humidity_rh <= 100.0, "read_humidity");
    }
    check_true!(chip.read_co2().map(|v| (0.0..=40_000.0).contains(&v)).unwrap_or(false), "read_co2_single");
    check_true!(chip.read_temperature().map(|v| (-20.0..=60.0).contains(&v)).unwrap_or(false), "read_temperature_single");
    check_true!(chip.read_humidity().map(|v| (0.0..=100.0).contains(&v)).unwrap_or(false), "read_humidity_single");
    check_true!(chip.data_ready().is_ok(), "data_ready");
    for _ in 0..60 {
        if chip.data_ready().unwrap_or(true) { break; }
        sleep_ms!(100);
    }
    check_true!(chip.read_measurement().is_ok(), "read_measurement");
    let offset = chip.get_temperature_offset().unwrap_or(4.0);
    check_true!(chip.set_temperature_offset(5.4).is_ok()
        && chip.get_temperature_offset().map(|v| v > 5.39 && v < 5.41).unwrap_or(false), "temperature_offset");
    chip.set_temperature_offset(offset).ok();
    let altitude = chip.get_altitude().unwrap_or(0);
    check_true!(chip.set_altitude(321).is_ok() && chip.get_altitude().ok() == Some(321), "altitude");
    chip.set_altitude(altitude).ok();
    check_true!(chip.set_ambient_pressure(101_300).is_ok() && chip.read().is_ok(), "ambient_pressure_read");
    let asc = chip.get_auto_calibration().unwrap_or(true);
    check_true!(chip.set_auto_calibration(!asc).is_ok() && chip.get_auto_calibration().ok() == Some(!asc), "auto_calibration");
    chip.set_auto_calibration(asc).ok();
    check_true!(chip.read_word(0xE4B8).is_ok(), "read_word");
    check_true!(chip.write_word(0xE000, 1013).is_ok() && chip.read().is_ok(), "write_word");
    check_true!(chip.stop_periodic().is_ok() && chip.start_low_power_periodic().is_ok() && chip.read().is_ok(), "low_power_read");
    chip.stop_periodic().ok();
    chip.measure_single_shot().ok(); // discard the first single shot after idle
    check_true!(chip.measure_single_shot().map(|m| (0.0..=40_000.0).contains(&m.co2_ppm) && (-20.0..=60.0).contains(&m.temperature_c)).unwrap_or(false), "single_shot");
    check_true!(chip.measure_single_shot_rht_only().map(|(t, rh)| (-20.0..=60.0).contains(&t) && (0.0..=100.0).contains(&rh)).unwrap_or(false), "single_shot_rht_only");
    check_true!(chip.start_periodic().is_ok(), "start_periodic");
    check_true!(chip.self_test().unwrap_or(false), "self_test");
    check_true!(chip.reinit().is_ok() && chip.read().is_ok(), "reinit_read");
    sleep_ms!(10);

    esp_println::println!("===DONE: {} passed, {} failed===", passed, failed);
    loop {
        sleep_ms!(1000);
    }
}
