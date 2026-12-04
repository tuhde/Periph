use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::temperature::{Mlx90632Error, Mlx90632Full, Mlx90632Minimal, Mlx90632Mode};
use std::thread::sleep;
use std::time::Duration;

macro_rules! check_true {
    ($cond:expr, $label:expr, $passed:expr, $failed:expr) => {
        if $cond { println!("PASS {}", $label); $passed += 1; }
        else      { println!("FAIL {}", $label); $failed += 1; }
    };
}

// Hardware test: no EEPROM write and no extended-range switch.
fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    const ADDR_DEFAULT: u8 = 0x3A;
    let addr: u8 = std::env::var("I2C_ADDR").ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(ADDR_DEFAULT);

    let mut passed = 0i32;
    let mut failed = 0i32;
    let mut delay = Delay;

    let i2c = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut minimal = Mlx90632Minimal::new(i2c, addr);
    check_true!(minimal.init(&mut delay).is_ok(), "minimal_init", passed, failed);
    let r = minimal.read(&mut delay);
    check_true!(matches!(r, Ok((o, a)) if a > -20.0 && a < 85.0 && o > -40.0 && o < 200.0), "minimal_read", passed, failed);

    let mut full = Mlx90632Full::new(minimal.release(), addr);
    check_true!(full.init(&mut delay).is_ok(), "full_init", passed, failed);
    let status = full.read_register(0x3FFF).unwrap_or(0);
    check_true!(status & 0x0100 != 0, "brown_out_set", passed, failed);
    check_true!(status & 0x0200 == 0, "eeprom_idle", passed, failed);
    let code = full.product_code().unwrap_or(0);
    check_true!(code != 0 && code != 0xFFFF, "product_code", passed, failed);
    let id = full.chip_id().unwrap_or([0; 3]);
    check_true!(id[0] | id[1] | id[2] != 0, "chip_id", passed, failed);
    let o = full.read_object(&mut delay).unwrap_or(f32::NAN);
    check_true!(o > -40.0 && o < 200.0, "read_object", passed, failed);
    let a = full.read_ambient(&mut delay).unwrap_or(f32::NAN);
    check_true!(a > -20.0 && a < 85.0, "read_ambient", passed, failed);
    check_true!(full.read_raw().map(|r| r.len()).unwrap_or(0) == 6, "read_raw", passed, failed);
    let pos = full.cycle_position().unwrap_or(0);
    check_true!(pos == 1 || pos == 2, "cycle_position", passed, failed);
    full.clear_new_data().expect("clear_new_data");
    check_true!(!full.new_data().unwrap_or(true), "new_data_cleared", passed, failed);
    sleep(Duration::from_millis(2500));
    check_true!(full.new_data().unwrap_or(false), "new_data_set", passed, failed);

    check_true!(full.set_emissivity(0.95).is_ok() && (full.get_emissivity() - 0.95).abs() < 1e-6, "emissivity_set", passed, failed);
    full.set_emissivity(1.0).expect("emissivity");
    check_true!(matches!(full.set_emissivity(0.0), Err(Mlx90632Error::InvalidArgument)), "emissivity_range", passed, failed);

    full.set_mode(Mlx90632Mode::Step).expect("mode");
    check_true!(full.read_register(0x3001).unwrap_or(0) & 6 == 4, "mode_step", passed, failed);
    let r = full.measure_once(&mut delay);
    check_true!(matches!(r, Ok((o, a)) if o > -40.0 && o < 200.0 && a > -20.0 && a < 85.0), "measure_once", passed, failed);
    full.set_mode(Mlx90632Mode::Continuous).expect("mode");
    let control = full.read_register(0x3001).unwrap_or(0);
    check_true!(control & 6 == 6, "mode_continuous", passed, failed);

    let rate = full.get_refresh_rate().unwrap_or(0.0);
    check_true!((0.5..=64.0).contains(&rate), "refresh_rate", passed, failed);
    check_true!(matches!(full.set_refresh_rate(&mut delay, 2.0, false), Err(Mlx90632Error::EepromGuard)), "refresh_rate_guard", passed, failed);
    check_true!(matches!(full.write_register(0x24D5, 0), Err(Mlx90632Error::Protected)), "write_register_eeprom", passed, failed);
    check_true!(full.write_register(0x3001, control).is_ok(), "write_register", passed, failed);

    check_true!(full.soft_reset(&mut delay).is_ok(), "soft_reset", passed, failed);
    check_true!(full.read_register(0x3FFF).unwrap_or(0) & 0x0100 != 0, "soft_reset_brown_out", passed, failed);
    let a = full.read_ambient(&mut delay).unwrap_or(f32::NAN);
    check_true!(a > -20.0 && a < 85.0, "after_reset", passed, failed);

    println!("===DONE: {} passed, {} failed===", passed, failed);
    std::process::exit(if failed == 0 { 0 } else { 1 });
}
