//! SGP40 hardware-in-loop test for Linux.
use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::gas::Sgp40Full;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x59);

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
    let mut chip = Sgp40Full::new(dev, delay, addr);

    chip.init().expect("init");
    check_true!(chip.serial_number().map(|v| v != 0 && v < (1u64 << 48)).unwrap_or(false), "serial_number");
    check_true!(chip.self_test().unwrap_or(false), "self_test");
    check_true!(chip.read().map(|m| m.voc_raw > 0 && m.voc_raw < 0xFFFF && m.voc_index == 0).unwrap_or(false), "read");
    sleep_ms!(1000);
    check_true!(chip.read_raw().map(|v| v > 0 && v < 0xFFFF).unwrap_or(false), "read_raw");
    sleep_ms!(1000);
    check_true!(chip.read_raw_compensated(45.0, 22.5).map(|v| v > 0 && v < 0xFFFF).unwrap_or(false), "read_raw_compensated");
    sleep_ms!(1000);
    check_true!(chip.read_voc_index().map(|v| (0..=500).contains(&v)).unwrap_or(false), "read_voc_index");
    chip.set_compensation(45.0, 22.5);
    sleep_ms!(1000);
    check_true!(chip.read().map(|m| m.voc_raw > 0).unwrap_or(false), "set_compensation");
    chip.clear_compensation();
    chip.reset_algorithm();
    check_true!(chip.read_voc_index().map(|v| v == 0).unwrap_or(false), "reset_algorithm");
    sleep_ms!(1000);
    let serial = chip.serial_number().unwrap_or(0);
    check_true!(chip.read_word(0x3682).map(|w| w as u64 == serial >> 32).unwrap_or(false), "read_word");
    check_true!(chip.write_command(0x260F, &[0x80, 0x00, 0x66, 0x66]).is_ok(), "write_command");
    sleep_ms!(50);
    check_true!(chip.heater_off().is_ok(), "heater_off");
    sleep_ms!(1000);
    check_true!(chip.read_raw().map(|v| v > 0 && v < 0xFFFF).unwrap_or(false), "after_heater_off");
    sleep_ms!(10);

    println!("===DONE: {} passed, {} failed===", passed, failed);
    if failed > 0 { std::process::exit(1); }
}
