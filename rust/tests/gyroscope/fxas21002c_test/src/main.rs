use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::gyroscope::{FXAS21002CFull, FXAS21002C_FIFO_CIRCULAR, FXAS21002C_FIFO_OFF,
                               FXAS21002C_MODE_ACTIVE, FXAS21002C_MODE_STANDBY};
use periph::connection::Connection;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x20);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    // FXAS21002CFull carries the Minimal API too, so one driver covers both stages.
    let mut gyro = FXAS21002CFull::new(Connection::new(dev), addr, Delay).expect("init");

    println!("=== FXAS21002C Rust Linux Test ===");
    let mut passed = 0;
    let mut failed = 0;
    let mut check = |label: &str, ok: bool| {
        if ok { println!("PASS {}", label); passed += 1; } else { println!("FAIL {}", label); failed += 1; }
    };

    let (x, y, z) = gyro.gyro().expect("read gyro");
    check("gyro() returns valid floats", !(x.is_nan() || y.is_nan() || z.is_nan()));
    check("gyro() at rest below 1 rad/s", x.abs() < 1.0 && y.abs() < 1.0 && z.abs() < 1.0);
    check("who_am_i() == 0xD7", gyro.who_am_i().unwrap() == 0xD7);
    check("configure() ok", gyro.configure(200.0, 500, 0, false).unwrap());
    check("set_high_pass() ok", gyro.set_high_pass(true, 1).unwrap());
    check("set_fifo() ok", gyro.set_fifo(FXAS21002C_FIFO_CIRCULAR, 10).unwrap());
    check("fifo_count() ok", gyro.fifo_count().is_ok());
    check("read_fifo() ok", gyro.read_fifo().is_ok());
    check("set_fifo(off) ok", gyro.set_fifo(FXAS21002C_FIFO_OFF, 0).unwrap());
    check("gyro_raw() ok", gyro.gyro_raw().is_ok());
    check("gyro_dps() ok", gyro.gyro_dps().is_ok());
    check("temperature() ok", gyro.temperature().is_ok());
    check("data_ready() ok", gyro.data_ready().is_ok());
    check("set_mode(standby) ok", gyro.set_mode(FXAS21002C_MODE_STANDBY).unwrap());
    check("set_mode(active) ok", gyro.set_mode(FXAS21002C_MODE_ACTIVE).unwrap());

    println!("=== DONE: {} passed, {} failed ===", passed, failed);
    if failed != 0 {
        std::process::exit(1);
    }
}
