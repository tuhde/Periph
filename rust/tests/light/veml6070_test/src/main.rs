use linux_embedded_hal::I2cdev;
use periph::chips::light::{VEML6070AckThreshold as AckThreshold, VEML6070Full, VEML6070IntegrationTime as IntegrationTime};

macro_rules! check_true {
    ($cond:expr, $label:expr, $passed:expr, $failed:expr) => {
        if $cond { println!("PASS {}", $label); $passed += 1; }
        else      { println!("FAIL {}", $label); $failed += 1; }
    };
}

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let mut passed = 0i32;
    let mut failed = 0i32;

    let i2c = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    #[allow(unused_macros)]
    macro_rules! sleep_ms { ($n:expr) => { std::thread::sleep(std::time::Duration::from_millis(($n) as u64)) }; }
    let mut chip = VEML6070Full::new(i2c);

    chip.init().expect("init");
    check_true!(chip.command() == 0x06, "init_command", passed, failed);
    check_true!(chip.integration_time() == IntegrationTime::T1, "integration_time_default", passed, failed);
    check_true!((chip.refresh_time(300.0).expect("refresh") - 0.125).abs() < 1e-6, "refresh_time_300k", passed, failed);
    sleep_ms!(250);
    check_true!(chip.read_uva().is_ok(), "read_uva", passed, failed);
    let e = chip.read_irradiance(300.0).expect("irradiance");
    check_true!(e >= 0.0 && e <= 2000.0, "read_irradiance_range", passed, failed);
    for it in [IntegrationTime::Half, IntegrationTime::T2, IntegrationTime::T4, IntegrationTime::T1] {
        chip.set_integration_time(it).expect("it");
        check_true!(chip.integration_time() == it, "integration_time_roundtrip", passed, failed);
    }
    sleep_ms!(250);
    check_true!(chip.read_uva().is_ok(), "read_uva_after_it", passed, failed);
    chip.shutdown().expect("shutdown");
    check_true!(chip.command() & 0x01 == 0x01, "shutdown_bit", passed, failed);
    chip.wake().expect("wake");
    check_true!(chip.command() == 0x06, "wake_bit", passed, failed);
    chip.set_ack(true, AckThreshold::Steps145).expect("ack");
    check_true!(chip.command() == 0x36, "set_ack_145", passed, failed);
    chip.disable_interrupt().expect("disable");
    check_true!(chip.command() == 0x16, "disable_interrupt", passed, failed);
    chip.enable_interrupt(AckThreshold::Steps102).expect("enable");
    check_true!(chip.command() == 0x26, "enable_interrupt_102", passed, failed);
    let p = chip.poll_interrupt().expect("poll");
    check_true!(p == 0 || p == 1, "poll_interrupt_value", passed, failed);
    chip.disable_interrupt().expect("disable");
    check_true!(chip.poll_interrupt().expect("poll") == 0, "poll_interrupt_released", passed, failed);
    sleep_ms!(250);
    check_true!(chip.read_uva().is_ok(), "read_uva_final", passed, failed);

    println!("===DONE: {} passed, {} failed===", passed, failed);
    if failed > 0 { std::process::exit(1); }
}
