//! AK8975 hardware-in-loop test for Linux.
use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::magnetometer::Ak8975Full;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x0C);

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
    let mut chip = Ak8975Full::new(dev, delay, addr);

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

    println!("===DONE: {} passed, {} failed===", passed, failed);
    if failed > 0 { std::process::exit(1); }
}
