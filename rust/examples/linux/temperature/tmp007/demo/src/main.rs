// Demo: non-contact thermometer with alarm. Four averages (1.01 s), object limits
// 20 °C..40 °C in interrupt mode with only the object high/low sources enabled,
// monitoring for 30 s, then comparator mode with a 35 °C / 30 °C hysteresis and
// power-down.
use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::temperature::{
    Tmp007Full, TMP007_I2C_ADDRESS, TMP007_SOURCE_OBJECT_HIGH, TMP007_SOURCE_OBJECT_LOW,
};
use std::thread::sleep;
use std::time::{Duration, Instant};

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    // Create TMP007 Full driver, (i2c, addr=0x40, delay) → Result
    let mut sensor = Tmp007Full::new(dev, TMP007_I2C_ADDRESS, Delay).expect("init TMP007");

    // --- Four averages (1.01 s), transient correction on ---
    sensor.set_conversion_rate(2).expect("set_conversion_rate");           // Set conversion rate, (rate) → Result<(), Tmp007Error>
    sensor.set_transient_correction(true).expect("set_transient_correction"); // Set transient correction, (enable) → ()
    println!("conversion time {} s", sensor.conversion_time().expect("conversion_time")); // Read conversion time, () → f32 s

    // --- Object limits 20..40 °C, interrupt mode, object high/low sources only ---
    sensor.set_object_limits(20.0, 40.0).expect("set_object_limits");     // Set object limits, (low, high) → ()
    sensor.set_die_limits(-20.0, 80.0).expect("set_die_limits");           // Set die limits, (low, high) → ()
    sensor.set_alert_mode(false).expect("set_alert_mode");                 // Set alert mode, (comparator) → ()
    sensor.enable_interrupt(TMP007_SOURCE_OBJECT_HIGH | TMP007_SOURCE_OBJECT_LOW).expect("enable_interrupt"); // Enable interrupt sources, (source) → Result<(), Tmp007Error>
    println!("object limits {:?}", sensor.get_object_limits().expect("get_object_limits")); // Read object limits, () → (f32, f32) °C

    // --- Monitor for 30 s ---
    let start = Instant::now();
    while start.elapsed() < Duration::from_secs(30) {
        while !sensor.data_ready().expect("data_ready") {                  // Read conversion-ready flag, () → bool
            sleep(Duration::from_millis(50));
        }
        if !sensor.data_valid().expect("data_valid") {                     // Read data validity, () → bool
            println!("invalid sample");
            continue;
        }
        let obj = sensor.object_temperature().expect("object_temperature"); // Read object temperature, () → f32 °C
        let die = sensor.die_temperature().expect("die_temperature");      // Read die temperature, () → f32 °C
        let volts = sensor.sensor_voltage().expect("sensor_voltage");      // Read thermopile voltage, () → f32 V
        let status = sensor.read_status().expect("read_status");           // Read STATUS, () → u16
        println!("object {:.2} °C  die {:.2} °C  {:.2} µV  status 0x{:04X}", obj, die, volts * 1e6, status);
        let flags = sensor.poll_interrupt().expect("poll_interrupt") | status; // Poll STATUS, () → u16
        if flags & TMP007_SOURCE_OBJECT_HIGH != 0 {
            println!("ALERT: object above limit, {:.2} °C", obj);
        }
        if flags & TMP007_SOURCE_OBJECT_LOW != 0 {
            println!("ALERT: object below limit, {:.2} °C", obj);
        }
    }

    // --- Comparator mode: 35 °C high, 30 °C low (hysteresis) ---
    sensor.set_object_limits(30.0, 35.0).expect("set_object_limits");     // Set object limits, (low, high) → ()
    sensor.set_alert_mode(true).expect("set_alert_mode");                  // Set alert mode, (comparator) → ()
    sensor.disable_interrupt(TMP007_SOURCE_OBJECT_HIGH | TMP007_SOURCE_OBJECT_LOW).expect("disable_interrupt"); // Disable interrupt sources, (source) → Result<(), Tmp007Error>
    println!("comparator mode, limits {:?}", sensor.get_object_limits().expect("get_object_limits")); // Read object limits, () → (f32, f32) °C

    // --- Power down, then resume and reset ---
    sensor.power_down().expect("power_down");                              // Power down, () → ()
    sleep(Duration::from_secs(1));
    sensor.power_up().expect("power_up");                                  // Power up, () → ()
    sensor.reset().expect("reset");                                        // Reset, () → Result<(), Tmp007Error>
}
