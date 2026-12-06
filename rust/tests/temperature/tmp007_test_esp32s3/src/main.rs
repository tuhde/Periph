//! TMP007 hardware-in-loop test for ESP32-S3. Wiring: GPIO1 -> SDA, GPIO2 -> SCL; ADR1 = ADR0 = GND (0x40).
#![no_std]
#![no_main]

use esp_backtrace as _;
use esp_bootloader_esp_idf::esp_app_desc;
use esp_hal::delay::Delay;
use esp_hal::i2c::master::{Config, I2c};
use esp_hal::main;
use esp_println::println;
use periph::chips::temperature::{Tmp007Full, Tmp007Minimal, TMP007_SOURCE_CONVERSION_READY};

esp_app_desc!();

macro_rules! check_true {
    ($cond:expr, $label:expr, $passed:expr, $failed:expr) => {
        if $cond { println!("PASS {}", $label); $passed += 1; }
        else      { println!("FAIL {}", $label); $failed += 1; }
    };
}

const ADDR: u8 = 0x40;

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
    let mut minimal = Tmp007Minimal::new(i2c, ADDR, Delay::new()).expect("init minimal");
    let obj = minimal.object_temperature().expect("object_temperature");
    let die = minimal.die_temperature().expect("die_temperature");
    check_true!(obj >= -40.0 && obj <= 125.0, "object_temperature_plausible", passed, failed);
    check_true!(die >= -40.0 && die <= 125.0, "die_temperature_plausible", passed, failed);
    let mut full = Tmp007Full::new(minimal.release(), ADDR, Delay::new()).expect("init full");
    check_true!(full.device_id().expect("device_id") == 0x0078, "device_id", passed, failed);
    let raw_t = full.object_temperature_raw().expect("raw") as f32 * 0.03125;
    check_true!((raw_t - obj).abs() < 2.0, "raw_matches_temperature", passed, failed);
    check_true!(full.data_valid().expect("data_valid"), "data_valid", passed, failed);
    check_true!(full.sensor_voltage().expect("voltage").abs() < 5.12e-3, "sensor_voltage_range", passed, failed);
    check_true!(full.read_status().is_ok(), "status_readable", passed, failed);

    full.set_conversion_rate(0).expect("set_conversion_rate");
    check_true!(full.conversion_time().expect("conversion_time") == 0.26, "conversion_time_fast", passed, failed);
    delay.delay_millis(600);
    check_true!(full.data_ready().expect("data_ready"), "data_ready_after_conversion", passed, failed);
    full.set_conversion_rate(2).expect("set_conversion_rate");
    check_true!(full.conversion_time().expect("conversion_time") == 1.01, "conversion_time_default", passed, failed);
    full.set_transient_correction(false).expect("tc off");
    full.set_transient_correction(true).expect("tc on");

    full.set_object_limits(20.0, 40.5).expect("set_object_limits");
    check_true!(full.get_object_limits().expect("get_object_limits") == (20.0, 40.5), "object_limits_roundtrip", passed, failed);
    full.set_die_limits(-10.0, 85.0).expect("set_die_limits");
    check_true!(full.get_die_limits().expect("get_die_limits") == (-10.0, 85.0), "die_limits_roundtrip", passed, failed);
    full.set_alert_mode(true).expect("comparator");
    full.set_alert_mode(false).expect("interrupt");

    let co = full.get_coefficients().expect("get_coefficients");
    check_true!((co.s0 - 0x260E as f32 * 4.5475e-18).abs() < 1e-15, "coefficients_default_s0", passed, failed);

    full.enable_interrupt(TMP007_SOURCE_CONVERSION_READY).expect("enable_interrupt");
    delay.delay_millis(1200);
    check_true!(full.poll_interrupt().expect("poll_interrupt") & TMP007_SOURCE_CONVERSION_READY != 0, "conversion_ready_flag", passed, failed);
    full.disable_interrupt(TMP007_SOURCE_CONVERSION_READY).expect("disable_interrupt");

    full.power_down().expect("power_down");
    full.power_up().expect("power_up");
    full.reset().expect("reset");
    check_true!(full.device_id().expect("device_id") == 0x0078, "reset_restores_id", passed, failed);
    let after = full.object_temperature().expect("object_temperature");
    check_true!(after >= -40.0 && after <= 125.0, "temperature_after_reset", passed, failed);

    println!("===DONE: {} passed, {} failed===", passed, failed);
    loop {
        delay.delay_millis(1000);
    }
}
