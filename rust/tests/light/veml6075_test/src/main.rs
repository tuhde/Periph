use linux_embedded_hal::I2cdev;
use linux_embedded_hal::Delay;
use periph::chips::light::Veml6075Full;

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
        .unwrap_or(0x10);

    let mut passed = 0i32;
    let mut failed = 0i32;

    let i2c = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut sensor = Veml6075Full::new(i2c, Delay, addr);

    sensor.init().expect("init");
    let r = sensor.read().expect("read");
    check_true!(r.uv_index == r.uv_index, "read_uv_index_not_nan", passed, failed);
    check_true!(sensor.device_id().expect("id") & 0x0FFF == 0x0026, "device_id", passed, failed);
    check_true!(sensor.read_all().is_ok(), "read_all", passed, failed);
    check_true!(sensor.read_comp().is_ok(), "read_comp", passed, failed);
    check_true!(sensor.read_uva_irradiance().expect("uva") >= 0.0
                && sensor.read_uvb_irradiance().expect("uvb") >= 0.0, "irradiance", passed, failed);
    sensor.set_integration_time(200).expect("it");
    check_true!(sensor.get_integration_time().expect("it") == 200, "integration_roundtrip", passed, failed);
    sensor.set_integration_time(100).expect("it");
    check_true!(sensor.set_high_dynamic(true).is_ok() && sensor.set_high_dynamic(false).is_ok(),
                "high_dynamic", passed, failed);
    check_true!(sensor.shutdown().is_ok() && sensor.power_on().is_ok(), "power_control", passed, failed);
    sensor.set_active_force(true).expect("af");
    check_true!(sensor.trigger().is_ok(), "trigger", passed, failed);
    sensor.set_active_force(false).expect("af");

    println!("===DONE: {} passed, {} failed===", passed, failed);
    if failed > 0 { std::process::exit(1); }
}
