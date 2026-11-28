use linux_embedded_hal::I2cdev;
use periph::chips::rtc::{Bq32000DateTime, Bq32000Full, Bq32000Minimal};

macro_rules! check_true {
    ($cond:expr, $label:expr, $passed:expr, $failed:expr) => {
        if $cond { println!("PASS {}", $label); $passed += 1; }
        else      { println!("FAIL {}", $label); $failed += 1; }
    };
}

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = 0x68;

    let mut passed = 0i32;
    let mut failed = 0i32;

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut minimal = Bq32000Minimal::new(dev, addr).expect("init BQ32000");
    let before = minimal.get_datetime().expect("get_datetime");
    check_true!(before.weekday <= 6, "minimal_get_datetime", passed, failed);
    drop(minimal);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut rtc = Bq32000Full::new(dev, addr).expect("init BQ32000 Full");

    let target = Bq32000DateTime { year: 2026, month: 11, day: 28, weekday: 6, hour: 12, minute: 0, second: 0 };
    rtc.set_datetime(target).expect("set_datetime");
    let dt = rtc.get_datetime().expect("get_datetime");
    check_true!(dt.year == 2026 && dt.month == 11 && dt.day == 28 && dt.weekday == 6, "datetime_roundtrip_date", passed, failed);
    check_true!(dt.hour == 12 && dt.minute == 0 && dt.second <= 2, "datetime_roundtrip_time", passed, failed);
    check_true!(!rtc.oscillator_failed().expect("oscillator_failed"), "oscillator_fail_cleared_by_set_datetime", passed, failed);

    rtc.set_century(true, 1).expect("set_century");
    check_true!(rtc.get_century().expect("get_century") == (true, 1), "century_roundtrip", passed, failed);
    check_true!(rtc.get_datetime().expect("get_datetime").hour == 12, "century_keeps_hour", passed, failed);
    rtc.set_century(false, 0).expect("set_century");

    rtc.set_calibration(12.2).expect("set_calibration");
    let ppm = rtc.get_calibration().expect("get_calibration");
    check_true!(ppm > 12.197 && ppm < 12.217, "calibration_positive", passed, failed);
    rtc.set_calibration(-20.0).expect("set_calibration");
    let ppm = rtc.get_calibration().expect("get_calibration");
    check_true!(ppm < -20.335 && ppm > -20.355, "calibration_negative", passed, failed);
    rtc.set_calibration(0.0).expect("set_calibration");

    rtc.set_irq(false).expect("set_irq");
    check_true!(rtc.read_register(0x07).expect("read_register") & 0xC0 == 0x00, "irq_low", passed, failed);
    rtc.set_irq(true).expect("set_irq");
    check_true!(rtc.read_register(0x07).expect("read_register") & 0xC0 == 0x80, "irq_high", passed, failed);

    rtc.disable_trickle_charge().expect("disable_trickle_charge");
    let cfg2 = rtc.read_register(0x09).expect("read_register");
    let tch2 = rtc.read_register(0x08).expect("read_register");
    check_true!(cfg2 & 0x0F == 0x0A && tch2 & 0x20 == 0, "trickle_disabled", passed, failed);

    println!("===DONE: {} passed, {} failed===", passed, failed);
    if failed > 0 { std::process::exit(1); }
}
