//! IST8310 hardware-in-loop test for Linux.
use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::magnetometer::Ist8310Full;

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
    let mut chip = Ist8310Full::new(dev, delay, addr);

    chip.init().expect("init");
    check_true!(chip.who_am_i().map(|v| v == 0x10).unwrap_or(false), "who_am_i");
    let field = chip.read_field().ok();
    check_true!(field.map(|(x, y, z)| x.abs() < 1600.0 && y.abs() < 1600.0 && z.abs() < 2500.0).unwrap_or(false), "read_field");
    check_true!(field.map(|(x, y, z)| { let m2 = x * x + y * y + z * z; m2 > 25.0 && m2 < 40000.0 }).unwrap_or(false), "field_magnitude");
    check_true!(chip.read_raw().is_ok(), "read_raw");
    check_true!(chip.heading(0.0).map(|h| (0.0..360.0).contains(&h)).unwrap_or(false), "heading");
    check_true!(chip.data_ready().map(|d| !d).unwrap_or(false), "data_ready_cleared");
    check_true!(chip.data_overrun().map(|d| !d).unwrap_or(false), "data_overrun");
    check_true!(chip.set_averaging(1, 1).is_ok() && chip.read_field().is_ok(), "averaging_1x");
    check_true!(chip.set_averaging(3, 1).is_err(), "averaging_invalid");
    chip.set_offset(1.0, 2.0, 3.0);
    check_true!(chip.get_offset() == (1.0, 2.0, 3.0), "offset");
    chip.set_offset(0.0, 0.0, 0.0);
    check_true!(chip.soft_reset().is_ok() && chip.who_am_i().map(|v| v == 0x10).unwrap_or(false), "soft_reset");
    sleep_ms!(10);

    println!("===DONE: {} passed, {} failed===", passed, failed);
    if failed > 0 { std::process::exit(1); }
}
