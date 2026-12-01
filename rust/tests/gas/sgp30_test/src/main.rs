//! SGP30 hardware-in-loop test for Linux.
use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::gas::Sgp30Full;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x58);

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
    let mut chip = Sgp30Full::new(dev, delay, addr);

    chip.init().expect("init");
    check_true!(chip.serial_id().map(|v| v != 0 && v < (1u64 << 48)).unwrap_or(false), "serial_id");
    check_true!(chip.feature_set().map(|v| v & 0xF000 == 0).unwrap_or(false), "feature_set");
    check_true!(chip.self_test().unwrap_or(false), "self_test");
    check_true!(chip.init_air_quality().is_ok(), "init_air_quality");
    check_true!(chip.read().map(|m| m.co2eq_ppm == 400 && m.tvoc_ppb == 0).unwrap_or(false), "read_init_phase");
    sleep_ms!(1000);
    check_true!(chip.read_co2eq().map(|v| (400..=60_000).contains(&v)).unwrap_or(false), "read_co2eq");
    sleep_ms!(1000);
    check_true!(chip.read_tvoc().map(|v| v <= 60_000).unwrap_or(false), "read_tvoc");
    check_true!(chip.read_raw().map(|(h2, eth)| h2 > 0 && h2 < 0xFFFF && eth > 0 && eth < 0xFFFF).unwrap_or(false), "read_raw");
    let baseline = chip.get_baseline();
    check_true!(baseline.is_ok(), "get_baseline");
    let (co2eq_base, tvoc_base) = baseline.unwrap_or((0, 0));
    check_true!(chip.set_baseline(co2eq_base, tvoc_base).is_ok() && chip.read().is_ok(), "set_baseline");
    check_true!(chip.set_humidity(11.57).is_ok(), "set_humidity");
    check_true!(chip.set_humidity_from_rh(50.0, 25.0).map(|ah| ah > 11.0 && ah < 12.0).unwrap_or(false), "set_humidity_from_rh");
    let features = chip.feature_set().ok();
    check_true!(chip.read_word(0x202F).ok() == features, "read_word");
    check_true!(chip.write_command(0x2061, &[0x0B, 0x92]).is_ok() && chip.read().is_ok(), "write_command");
    sleep_ms!(10);

    println!("===DONE: {} passed, {} failed===", passed, failed);
    if failed > 0 { std::process::exit(1); }
}
