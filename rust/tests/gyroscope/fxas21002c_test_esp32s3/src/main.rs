//! FXAS21002C hardware-in-loop test for ESP32-S3.
//! Wiring: GPIO4 -> SDA, GPIO5 -> SCL; SA0 low (address 0x20).
#![no_std]
#![no_main]

use esp_backtrace as _;
use esp_bootloader_esp_idf::esp_app_desc;
use esp_hal::delay::Delay;
use esp_hal::i2c::master::{Config, I2c};
use esp_hal::main;
use esp_hal::time::Rate;
use esp_println::println;
use periph::chips::gyroscope::{
    FXAS21002CFull, FXAS21002C_FIFO_CIRCULAR, FXAS21002C_FIFO_OFF, FXAS21002C_MODE_ACTIVE,
    FXAS21002C_MODE_STANDBY,
};
use periph::connection::Connection;

esp_app_desc!();

macro_rules! check_true {
    ($cond:expr, $label:expr, $passed:expr, $failed:expr) => {
        if $cond { println!("PASS {}", $label); $passed += 1; }
        else      { println!("FAIL {}", $label); $failed += 1; }
    };
}

#[main]
fn main() -> ! {
    let peripherals = esp_hal::init(esp_hal::Config::default());

    let mut passed = 0i32;
    let mut failed = 0i32;

    let i2c = I2c::new(peripherals.I2C0, Config::default().with_frequency(Rate::from_khz(100)))
        .unwrap()
        .with_sda(peripherals.GPIO4)
        .with_scl(peripherals.GPIO5);

    // FXAS21002CFull carries the Minimal API too, so one driver covers both stages.
    let mut gyro = FXAS21002CFull::new(Connection::new(i2c), 0x20, Delay::new()).expect("init FXAS21002C");

    let (x, y, z) = gyro.gyro().expect("read gyro");
    check_true!(!(x.is_nan() || y.is_nan() || z.is_nan()), "gyro_returns_valid_floats", passed, failed);
    // At rest every axis should be well under 1 rad/s.
    check_true!(x.abs() < 1.0 && y.abs() < 1.0 && z.abs() < 1.0, "gyro_at_rest", passed, failed);

    check_true!(gyro.who_am_i().unwrap_or(0) == 0xD7, "who_am_i", passed, failed);
    check_true!(gyro.configure(200.0, 500, 0, false).unwrap_or(false), "configure_ok", passed, failed);
    check_true!(gyro.set_high_pass(true, 1).unwrap_or(false), "set_high_pass_ok", passed, failed);
    check_true!(gyro.set_fifo(FXAS21002C_FIFO_CIRCULAR, 10).unwrap_or(false), "set_fifo_ok", passed, failed);
    check_true!(gyro.fifo_count().is_ok(), "fifo_count_ok", passed, failed);
    check_true!(gyro.read_fifo().is_ok(), "read_fifo_ok", passed, failed);
    check_true!(gyro.set_fifo(FXAS21002C_FIFO_OFF, 0).unwrap_or(false), "set_fifo_off_ok", passed, failed);
    check_true!(gyro.gyro_raw().is_ok(), "gyro_raw_ok", passed, failed);
    check_true!(gyro.temperature().is_ok(), "temperature_ok", passed, failed);
    check_true!(gyro.data_ready().is_ok(), "data_ready_ok", passed, failed);
    check_true!(gyro.set_mode(FXAS21002C_MODE_STANDBY).unwrap_or(false), "set_mode_standby_ok", passed, failed);
    check_true!(gyro.set_mode(FXAS21002C_MODE_ACTIVE).unwrap_or(false), "set_mode_active_ok", passed, failed);

    println!("===DONE: {} passed, {} failed===", passed, failed);

    loop {}
}
