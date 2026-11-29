use linux_embedded_hal::I2cdev;
use linux_embedded_hal::Delay;
use periph::chips::light::{
    Tsl2591Error, Tsl2591Full, TSL2591_ATIME_100MS, TSL2591_ATIME_200MS, TSL2591_AUTO_GAIN_MAX_COUNT,
    TSL2591_AUTO_GAIN_MIN_COUNT, TSL2591_GAIN_LOW, TSL2591_GAIN_MAX, TSL2591_GAIN_MEDIUM,
};

macro_rules! check_true {
    ($cond:expr, $label:expr, $passed:expr, $failed:expr) => {
        if $cond { println!("PASS {}", $label); $passed += 1; }
        else      { println!("FAIL {}", $label); $failed += 1; }
    };
}

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR").ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x29);

    let mut passed = 0i32;
    let mut failed = 0i32;

    let i2c = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut sensor = Tsl2591Full::new(i2c, Delay, addr);

    sensor.init().expect("init");
    let ok = match sensor.read() {
        Ok(lx) => (0.0..=100000.0).contains(&lx),
        Err(Tsl2591Error::Saturated { .. }) => true,
        Err(_) => false,
    };
    check_true!(ok, "read_lux_in_range", passed, failed);
    check_true!(sensor.device_id().expect("id") == 0x50, "device_id", passed, failed);
    check_true!(sensor.data_valid().expect("valid"), "data_valid", passed, failed);
    check_true!(sensor.read_raw().is_ok(), "read_raw", passed, failed);

    sensor.set_gain(TSL2591_GAIN_LOW).expect("gain");
    sensor.set_integration_time(TSL2591_ATIME_200MS).expect("atime");
    check_true!(sensor.get_gain() == TSL2591_GAIN_LOW && sensor.get_integration_time() == TSL2591_ATIME_200MS,
                "gain_integration_roundtrip", passed, failed);
    check_true!((sensor.integration_time() - 0.2).abs() < 1e-4, "integration_time_s", passed, failed);
    sensor.set_integration_time(TSL2591_ATIME_100MS).expect("atime");
    let gain = sensor.auto_gain(TSL2591_AUTO_GAIN_MIN_COUNT, TSL2591_AUTO_GAIN_MAX_COUNT).expect("auto");
    check_true!(gain <= TSL2591_GAIN_MAX, "auto_gain_valid", passed, failed);

    sensor.set_thresholds(0, 65535, false).expect("thr");
    sensor.set_thresholds(0, 65535, true).expect("thr");
    check_true!(sensor.set_persistence(3).is_ok(), "set_persistence", passed, failed);
    sensor.force_interrupt().expect("force");
    check_true!(sensor.status().expect("status").aint, "force_interrupt_status", passed, failed);
    sensor.clear_interrupt(false, true).expect("clear");
    let st = sensor.status().expect("status");
    check_true!(!st.aint && !st.npintr, "clear_interrupt_status", passed, failed);
    check_true!(sensor.poll_interrupt().expect("poll") == 0, "poll_interrupt_none", passed, failed);
    sensor.disable().expect("disable");
    sensor.enable().expect("enable");
    check_true!(sensor.read_raw().is_ok(), "enable_reads", passed, failed);
    sensor.reset().expect("reset");
    check_true!(sensor.get_gain() == TSL2591_GAIN_MEDIUM, "reset_defaults", passed, failed);

    println!("===DONE: {} passed, {} failed===", passed, failed);
    if failed > 0 { std::process::exit(1); }
}
