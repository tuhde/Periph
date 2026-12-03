//! SPS30 hardware-in-loop test for Linux.
use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::gas::Sps30Full;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x69);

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
    let mut chip = Sps30Full::new(dev, delay, addr);

    chip.init().expect("init");
    check_true!(chip.article_code().map(|s| !s.as_str().is_empty()).unwrap_or(false), "article_code");
    check_true!(chip.serial_number().map(|s| !s.as_str().is_empty()).unwrap_or(false), "serial_number");
    check_true!(chip.get_cleaning_interval().is_ok(), "get_cleaning_interval");
    let m = chip.read();
    check_true!(m.as_ref().map(|m| m.pm1_0 >= 0.0 && m.pm10 <= 1000.0).unwrap_or(false), "read");
    check_true!(m.map(|m| m.pm1_0 <= m.pm2_5 && m.pm2_5 <= m.pm4_0 && m.pm4_0 <= m.pm10).unwrap_or(false), "read_order");
    check_true!(chip.read_all().map(|a| (0.0..=10.0).contains(&a.typical_size_um)).unwrap_or(false), "read_all");
    check_true!(chip.read_number_concentration().map(|n| n.nc0_5 >= 0.0 && n.nc0_5 <= n.nc1_0 && n.nc1_0 <= n.nc10 && n.nc10 <= 3000.0).unwrap_or(false), "read_number_concentration");
    check_true!(chip.data_ready().map(|r| !r).unwrap_or(false), "data_ready_after_read");
    sleep_ms!(1500);
    check_true!(chip.data_ready().unwrap_or(false), "data_ready");
    check_true!(chip.read_word(0x0202).is_ok(), "read_word");
    check_true!(chip.stop().is_ok(), "stop");
    sleep_ms!(1500);
    check_true!(chip.data_ready().map(|r| !r).unwrap_or(false), "stopped");
    check_true!(chip.write_command(0x0010, &[0x03, 0x00]).is_ok(), "write_command");
    check_true!(chip.read().is_ok(), "read_after_write_command");
    check_true!(chip.reset().is_ok(), "reset");
    check_true!(chip.start().is_ok(), "start");
    check_true!(chip.read().is_ok(), "read_after_reset");
    check_true!(chip.stop().is_ok(), "stop_end");

    println!("===DONE: {} passed, {} failed===", passed, failed);
    if failed > 0 { std::process::exit(1); }
}
