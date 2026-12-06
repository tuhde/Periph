//! ITG3200 hardware-in-loop test for ESP32-S3. Wiring: GPIO1 -> SDA, GPIO2 -> SCL; AD0 low (0x68).
#![no_std]
#![no_main]

use esp_backtrace as _;
use esp_bootloader_esp_idf::esp_app_desc;
use esp_hal::delay::Delay;
use esp_hal::i2c::master::{Config, I2c};
use esp_hal::main;
use esp_println::println;
use periph::chips::gyroscope::{Itg3200Full, ITG3200_SOURCE_DATA_READY};

esp_app_desc!();

macro_rules! check_true {
    ($cond:expr, $label:expr, $passed:expr, $failed:expr) => {
        if $cond { println!("PASS {}", $label); $passed += 1; }
        else      { println!("FAIL {}", $label); $failed += 1; }
    };
}

fn small(v: (f32, f32, f32), lim: f32) -> bool {
    v.0.abs() < lim && v.1.abs() < lim && v.2.abs() < lim
}

const ADDR: u8 = 0x68;

#[main]
fn main() -> ! {
    let peripherals = esp_hal::init(esp_hal::Config::default());
    let delay = Delay::new();

    let mut passed = 0i32;
    let mut failed = 0i32;

    let i2c = I2c::new(peripherals.I2C0, Config::default())
        .expect("i2c config")
        .with_sda(peripherals.GPIO1)
        .with_scl(peripherals.GPIO2);
    let mut full = Itg3200Full::new(i2c, ADDR, Delay::new()).expect("init");
    delay.delay_millis(100);

    check_true!(full.who_am_i().expect("who_am_i") & 0x7E == 0x68, "who_am_i", passed, failed);
    check_true!(small(full.read_gyro().expect("read_gyro"), 50.0), "rates_at_rest_plausible", passed, failed);
    let raw = full.read_raw().expect("read_raw");
    check_true!(raw.0.abs() < 800, "raw_plausible", passed, failed);
    let t = full.read_temperature().expect("temperature");
    check_true!(t >= -40.0 && t <= 125.0, "temperature_plausible", passed, failed);
    let (t2, _) = full.read_all().expect("read_all");
    check_true!((t2 - t).abs() < 5.0, "read_all", passed, failed);

    check_true!(full.get_sample_rate() == 1000.0, "default_sample_rate", passed, failed);
    full.set_sample_rate(100.0).expect("set_sample_rate");
    check_true!(full.get_sample_rate() == 100.0, "set_sample_rate", passed, failed);
    full.set_dlpf(42).expect("set_dlpf");
    check_true!((full.get_sample_rate() - 100.0).abs() < 1.0, "set_dlpf_keeps_rate", passed, failed);
    full.set_dlpf(256).expect("set_dlpf");
    full.set_sample_rate(1000.0).expect("set_sample_rate");

    check_true!(full.set_clock_source(0).is_ok() && full.set_clock_source(1).is_ok(), "clock_source", passed, failed);
    check_true!(full.set_clock_source(6).is_err(), "clock_source_invalid", passed, failed);
    full.set_standby(false, false, true).expect("standby");
    full.set_standby(false, false, false).expect("standby");
    full.sleep().expect("sleep");
    full.wake().expect("wake");
    delay.delay_millis(50);
    check_true!(true, "standby_sleep_wake", passed, failed);

    let off = full.calibrate(20).expect("calibrate");
    check_true!(small(off, 20.0), "calibrate_offset_small", passed, failed);
    check_true!(small(full.read_gyro().expect("read_gyro"), 5.0), "calibrated_rate_near_zero", passed, failed);
    full.set_offset(0.0, 0.0, 0.0);
    check_true!(full.get_offset() == (0.0, 0.0, 0.0), "offset_cleared", passed, failed);

    full.configure_interrupt(false, false, true, true).expect("configure_interrupt");
    full.enable_interrupt(ITG3200_SOURCE_DATA_READY).expect("enable");
    delay.delay_millis(50);
    check_true!(full.poll_interrupt().expect("poll") & ITG3200_SOURCE_DATA_READY != 0, "data_ready_flag", passed, failed);
    full.disable_interrupt(ITG3200_SOURCE_DATA_READY).expect("disable");

    full.reset().expect("reset");
    check_true!(full.get_sample_rate() == 1000.0, "reset_restores_defaults", passed, failed);

    println!("===DONE: {} passed, {} failed===", passed, failed);
    loop {
        delay.delay_millis(1000);
    }
}
