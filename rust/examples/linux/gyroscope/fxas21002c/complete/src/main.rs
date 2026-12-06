use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::gyroscope::{
    FXAS21002CFull, FXAS21002C_AXIS_X, FXAS21002C_AXIS_Y, FXAS21002C_AXIS_Z, FXAS21002C_FIFO_CIRCULAR,
    FXAS21002C_SOURCE_RATE_THRESHOLD,
};
use periph::connection::Connection;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x20);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    // Create FXAS21002C driver, (connection, addr=0x20, delay) → Result
    let mut gyro = FXAS21002CFull::new(Connection::new(dev), addr, Delay).expect("init FXAS21002C");

    // Configure, (odr Hz, full_scale dps, bandwidth 0-2, double_range) → Result<bool>
    gyro.configure(200.0, 500, 0, false).expect("configure");
    // sets ODR=200 Hz, full scale=±500 dps, LPF widest, FS_DOUBLE off

    // Set high-pass filter, (enable, cutoff 0-3) → Result<bool>
    gyro.set_high_pass(true, 1).expect("set_high_pass");
    // enables the HPF with cutoff code 1

    // Configure FIFO, (mode, watermark 0-32) → Result<bool>
    gyro.set_fifo(FXAS21002C_FIFO_CIRCULAR, 16).expect("set_fifo");
    // circular buffer with a watermark flag at 16 samples

    // Set rate threshold, (threshold_dps, axes mask, count, latch, clear_on_below) → Result<bool>
    gyro.set_rate_threshold(100.0, FXAS21002C_AXIS_X | FXAS21002C_AXIS_Y | FXAS21002C_AXIS_Z, 5, true, false)
        .expect("set_rate_threshold");
    // flags |rate| above 100 dps on any axis for 5 samples, latched

    // Set INT pin electrical mode, (active_high, open_drain) → Result
    gyro.set_interrupt_pin(false, false).expect("set_interrupt_pin");
    // INT pins active-low push-pull

    // Enable interrupt source, (source, pin 1/2) → Result<bool>
    gyro.enable_interrupt(FXAS21002C_SOURCE_RATE_THRESHOLD, 1).expect("enable_interrupt");
    // routes the rate-threshold event to INT1

    // Set auto-increment wrap, (enable) → Result
    gyro.set_wrap_to_one(false).expect("set_wrap_to_one");
    // register pointer wraps to STATUS after OUT_Z_LSB

    // Read WHO_AM_I, () → Result<u8>
    println!("WHO_AM_I: 0x{:02X}", gyro.who_am_i().expect("who_am_i"));
    // returns 0xD7
    // Read temperature, () → Result<i8> °C
    println!("temperature: {} degC", gyro.temperature().expect("temperature"));
    // Read DR_STATUS, () → Result<u8>
    println!("status: 0x{:02X}", gyro.read_status().expect("read_status"));

    loop {
        // Check data ready, () → Result<bool>
        if gyro.data_ready().expect("data_ready") {
            // Read angular rate, () → Result<(f32, f32, f32)> rad/s
            let (x, y, z) = gyro.gyro().expect("gyro");
            // Read angular rate, () → Result<(f32, f32, f32)> deg/s
            let (dx, dy, dz) = gyro.gyro_dps().expect("gyro_dps");
            // Read raw counts, () → Result<(i16, i16, i16)>
            let (rx, ry, rz) = gyro.gyro_raw().expect("gyro_raw");
            println!("rad/s=({:.3},{:.3},{:.3}) dps=({:.1},{:.1},{:.1}) raw=({},{},{})",
                     x, y, z, dx, dy, dz, rx, ry, rz);
            // Read FIFO sample count, () → Result<u8>
            if gyro.fifo_count().expect("fifo_count") >= 16 {
                // Drain the FIFO, () → Result<Vec<(f32, f32, f32)>> rad/s
                let samples = gyro.read_fifo().expect("read_fifo");
                println!("FIFO: {} samples", samples.len());
            }
            // Read interrupt sources, () → Result<u8>
            let flags = gyro.poll_interrupt().expect("poll_interrupt");
            if flags & FXAS21002C_SOURCE_RATE_THRESHOLD != 0 {
                // Read RT_SRC (clears latch), () → Result<u8>
                println!("rate threshold: 0x{:02X}", gyro.read_rate_threshold().expect("rt"));
            }
        }
        std::thread::sleep(std::time::Duration::from_millis(5));
    }
}
