//! SCD30 hardware-in-loop test for Linux.
use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::gas::Scd30Full;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x61);

    let mut passed = 0i32;
    let mut failed = 0i32;
    macro_rules! check_true {
        ($cond:expr, $label:expr) => {
            if $cond { println!("PASS {}", $label); passed += 1; }
            else      { println!("FAIL {}", $label); failed += 1; }
        };
    }

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let delay = Delay;
    macro_rules! sleep_ms { ($n:expr) => { std::thread::sleep(std::time::Duration::from_millis($n)) }; }
    let mut chip = Scd30Full::new(dev, delay, addr);

    chip.init().expect("init");
    check_true!(chip.firmware_version().is_ok(), "firmware_version");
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
    for _ in 0..40 {
        if chip.data_ready().unwrap_or(true) { break; }
        sleep_ms!(100);
    }
    check_true!(chip.read_measurement().is_ok(), "read_measurement");
    let interval = chip.get_interval().unwrap_or(2);
    check_true!(chip.set_interval(3).is_ok() && chip.get_interval().ok() == Some(3), "interval");
    chip.set_interval(interval).ok();
    let asc = chip.get_auto_calibration().unwrap_or(false);
    check_true!(chip.set_auto_calibration(!asc).is_ok() && chip.get_auto_calibration().ok() == Some(!asc), "auto_calibration");
    chip.set_auto_calibration(asc).ok();
    check_true!(chip.get_forced_calibration().map(|v| (400..=2000).contains(&v)).unwrap_or(false), "forced_calibration");
    let offset = chip.get_temperature_offset().unwrap_or(0.0);
    check_true!(chip.set_temperature_offset(1.23).is_ok()
        && chip.get_temperature_offset().map(|v| v > 1.225 && v < 1.235).unwrap_or(false), "temperature_offset");
    chip.set_temperature_offset(offset).ok();
    let altitude = chip.get_altitude().unwrap_or(0);
    check_true!(chip.set_altitude(321).is_ok() && chip.get_altitude().ok() == Some(321), "altitude");
    chip.set_altitude(altitude).ok();
    check_true!(chip.read_word(0x4600).ok() == chip.get_interval().ok(), "read_word");
    check_true!(chip.write_word(0x4600, interval).is_ok() && chip.get_interval().ok() == Some(interval), "write_word");
    check_true!(chip.stop().is_ok() && chip.start(101_300).is_ok() && chip.read().is_ok(), "start_pressure_read");
    check_true!(chip.start(0).is_ok(), "start");
    check_true!(chip.soft_reset().is_ok() && chip.read().is_ok(), "soft_reset_read");
    sleep_ms!(10);

    println!("===DONE: {} passed, {} failed===", passed, failed);
    if failed > 0 { std::process::exit(1); }
}
