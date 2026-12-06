use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::temperature::{Tmp007Full, Tmp007Minimal, TMP007_SOURCE_CONVERSION_READY};
use std::thread::sleep;
use std::time::Duration;

macro_rules! check_true {
    ($cond:expr, $label:expr, $passed:expr, $failed:expr) => {
        if $cond { println!("PASS {}", $label); $passed += 1; }
        else      { println!("FAIL {}", $label); $failed += 1; }
    };
}

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    const ADDR_DEFAULT: u8 = 0x40;
    let addr: u8 = std::env::var("I2C_ADDR").ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(ADDR_DEFAULT);

    let mut passed = 0i32;
    let mut failed = 0i32;

    let i2c = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut minimal = Tmp007Minimal::new(i2c, addr, Delay).expect("init minimal");
    let obj = minimal.object_temperature().expect("object_temperature");
    let die = minimal.die_temperature().expect("die_temperature");
    check_true!(obj >= -40.0 && obj <= 125.0, "object_temperature_plausible", passed, failed);
    check_true!(die >= -40.0 && die <= 125.0, "die_temperature_plausible", passed, failed);
    let mut full = Tmp007Full::new(minimal.release(), addr, Delay).expect("init full");
    check_true!(full.device_id().expect("device_id") == 0x0078, "device_id", passed, failed);
    let raw_t = full.object_temperature_raw().expect("raw") as f32 * 0.03125;
    check_true!((raw_t - obj).abs() < 2.0, "raw_matches_temperature", passed, failed);
    check_true!(full.data_valid().expect("data_valid"), "data_valid", passed, failed);
    check_true!(full.sensor_voltage().expect("voltage").abs() < 5.12e-3, "sensor_voltage_range", passed, failed);
    check_true!(full.read_status().is_ok(), "status_readable", passed, failed);

    full.set_conversion_rate(0).expect("set_conversion_rate");
    check_true!(full.conversion_time().expect("conversion_time") == 0.26, "conversion_time_fast", passed, failed);
    sleep(Duration::from_millis(600));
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
    sleep(Duration::from_millis(1200));
    check_true!(full.poll_interrupt().expect("poll_interrupt") & TMP007_SOURCE_CONVERSION_READY != 0, "conversion_ready_flag", passed, failed);
    full.disable_interrupt(TMP007_SOURCE_CONVERSION_READY).expect("disable_interrupt");

    full.power_down().expect("power_down");
    full.power_up().expect("power_up");
    full.reset().expect("reset");
    check_true!(full.device_id().expect("device_id") == 0x0078, "reset_restores_id", passed, failed);
    let after = full.object_temperature().expect("object_temperature");
    check_true!(after >= -40.0 && after <= 125.0, "temperature_after_reset", passed, failed);

    println!("===DONE: {} passed, {} failed===", passed, failed);
    if failed != 0 {
        std::process::exit(1);
    }
}
