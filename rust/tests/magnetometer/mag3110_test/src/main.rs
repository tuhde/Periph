//! MAG3110 hardware-in-loop test for Linux.
use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::magnetometer::Mag3110Full;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x0E);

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
    let mut chip = Mag3110Full::new(dev, delay, addr);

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

    println!("===DONE: {} passed, {} failed===", passed, failed);
    if failed > 0 { std::process::exit(1); }
}
