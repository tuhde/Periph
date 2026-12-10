use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::imu::Lsm6dslFull;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x6A);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut delay = Delay;
    let mut imu = Lsm6dslFull::new(dev, addr, &mut delay).expect("init");

    let mut passed = 0i32;
    let mut failed = 0i32;

    macro_rules! check_true {
        ($cond:expr, $label:expr) => {
            if $cond { println!("PASS {}", $label); passed += 1; }
            else      { println!("FAIL {}", $label); failed += 1; }
        };
    }

    let (ax, ay, az) = imu.accel().expect("read accel");
    let g_mag = (ax * ax + ay * ay + az * az).sqrt();
    check_true!(g_mag > 7.0 && g_mag < 12.6, "gravity magnitude");
    let (gx, gy, gz) = imu.gyro().expect("read gyro");
    check_true!(gx.abs() < 10.0 && gy.abs() < 10.0 && gz.abs() < 10.0, "gyro finite");

    let (_, _, tc) = imu.read_all().expect("read_all");
    check_true!(tc > -40.0 && tc < 85.0, "read_all temp range");
    let t = imu.temperature().expect("read temp");
    check_true!((t - tc).abs() < 5.0, "temperature matches");

    let (rax, ray, raz) = imu.accel_raw().expect("accel raw");
    let raw_mag = ((rax as f32) * (rax as f32) + (ray as f32) * (ray as f32) + (raz as f32) * (raz as f32)).sqrt();
    check_true!(raw_mag > 8000.0 && raw_mag < 24000.0, "accel_raw gravity");
    let _ = imu.gyro_raw().expect("gyro raw");

    imu.enable_timestamp(true, false).expect("enable timestamp");
    let ts1 = imu.timestamp().expect("timestamp");
    std::thread::sleep(std::time::Duration::from_millis(200));
    check_true!(imu.timestamp().expect("timestamp") != ts1, "timestamp advances");

    imu.configure_accel(1, 5, false).expect("configure accel");
    imu.configure_gyro(2, 5, false).expect("configure gyro");
    std::thread::sleep(std::time::Duration::from_millis(200));
    let (bx, by, bz) = imu.accel().expect("accel after reconfig");
    let mag2 = (bx * bx + by * by + bz * bz).sqrt();
    check_true!(mag2 > 7.0 && mag2 < 12.6, "accel after reconfig");
    imu.configure_accel(0, 4, false).expect("configure accel");
    imu.configure_gyro(1, 4, false).expect("configure gyro");
    imu.configure_gyro_filters(true, 1, false, 0).expect("gyro filters");
    std::thread::sleep(std::time::Duration::from_millis(200));

    imu.configure_fifo(6, 4, 1, 1, 30, false, false).expect("configure fifo");
    std::thread::sleep(std::time::Duration::from_millis(500));
    check_true!(imu.fifo_count().expect("fifo count") > 0, "fifo_count non-zero");
    let mut fifo = [0u8; 96];
    let got = imu.read_fifo(&mut fifo).expect("read fifo");
    check_true!(got > 0, "read_fifo returns words");
    imu.reset_fifo().expect("reset fifo");
    imu.configure_fifo(0, 4, 1, 1, 0, false, false).expect("bypass");
    std::thread::sleep(std::time::Duration::from_millis(100));

    imu.configure_pedometer(16, false, 13, 6, &mut delay).expect("pedometer");
    imu.enable_pedometer(true).expect("enable pedometer");
    std::thread::sleep(std::time::Duration::from_millis(100));
    check_true!(imu.step_count().expect("step count") < 100, "step_count readable");
    imu.enable_pedometer(false).expect("disable pedometer");

    imu.configure_tap(1.0, 0b111, 2, 2, 3, true).expect("tap");
    imu.configure_free_fall(312, 3).expect("free fall");
    imu.configure_orientation(80, false).expect("orientation");
    let status = imu.poll_interrupt().expect("poll interrupt");
    check_true!(status != 0xFFFF, "poll_interrupt callable");

    println!("===DONE: {} passed, {} failed===", passed, failed);
    std::process::exit(if failed == 0 { 0 } else { 1 });
}
