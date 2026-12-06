use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::temperature::{
    Tmp007Coefficient, Tmp007Full, TMP007_I2C_ADDRESS, TMP007_SOURCE_CONVERSION_READY,
};
use std::thread::sleep;
use std::time::Duration;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    // Create TMP007 Full driver, (i2c, addr=0x40, delay) → Result
    // checks DEVICE_ID == 0x0078, keeps the power-on configuration
    let mut sensor = Tmp007Full::new(dev, TMP007_I2C_ADDRESS, Delay).expect("init TMP007");

    println!("device id 0x{:04X}", sensor.device_id().expect("device_id")); // Read device ID, () → u16
                                                                            // 0x0078
    let obj = sensor.object_temperature().expect("object_temperature");    // Read object temperature, () → f32 °C
                                                                            // waits for the first conversion; TOBJ >> 2 × 0.03125
    let die = sensor.die_temperature().expect("die_temperature");          // Read die temperature, () → f32 °C
    println!("object {:.3} °C, die {:.3} °C", obj, die);
    println!("raw {} {}", sensor.object_temperature_raw().expect("raw"),    // Read raw object count, () → i16
        sensor.die_temperature_raw().expect("raw"));                        // Read raw die count, () → i16
                                                                            // signed 14-bit counts, 0.03125 °C per LSB
    println!("voltage {:.3e} V", sensor.sensor_voltage().expect("voltage")); // Read thermopile voltage, () → f32 V
                                                                            // 156.25 nV per LSB
    println!("valid {}", sensor.data_valid().expect("data_valid"));         // Read data validity, () → bool
                                                                            // TOBJ bit 0 (nDV) = 0
    println!("ready {}", sensor.data_ready().expect("data_ready"));         // Read conversion-ready flag, () → bool
                                                                            // CRTF, cleared by the read
    println!("status 0x{:04X}", sensor.read_status().expect("read_status")); // Read STATUS, () → u16
                                                                            // clears latched interrupt-mode flags

    sensor.set_conversion_rate(1).expect("set_conversion_rate");           // Set conversion rate, (rate) → Result<(), Tmp007Error>
                                                                            // 0..7; 1 = 2 averages, 0.51 s; restarts the conversion
    println!("conversion time {}", sensor.conversion_time().expect("conversion_time")); // Read conversion time, () → f32 s
    sensor.set_transient_correction(true).expect("set_transient_correction"); // Set transient correction, (enable) → ()
                                                                            // TC bit, enables the output filter

    sensor.set_object_limits(20.0, 40.0).expect("set_object_limits");      // Set object limits, (low, high) → ()
                                                                            // 0.5 °C resolution, -256..+255.5 °C
    sensor.set_die_limits(0.0, 60.0).expect("set_die_limits");             // Set die limits, (low, high) → ()
    println!("object limits {:?}", sensor.get_object_limits().expect("get_object_limits")); // Read object limits, () → (f32, f32) °C
    println!("die limits {:?}", sensor.get_die_limits().expect("get_die_limits")); // Read die limits, () → (f32, f32) °C
    sensor.set_alert_mode(false).expect("set_alert_mode");                 // Set alert mode, (comparator) → ()
                                                                            // false = interrupt mode (flags latch until STATUS is read)

    let coefficients = sensor.get_coefficients().expect("get_coefficients"); // Read coefficients, () → Tmp007Coefficients
                                                                            // S0, A1, A2, B0, B1, B2, C2, TC0, TC1
    println!("coefficients {:?}", coefficients);
    sensor.set_coefficients(&coefficients).expect("set_coefficients");     // Write all coefficients, (&Tmp007Coefficients) → ()
    sensor.set_coefficient(Tmp007Coefficient::S0, coefficients.s0).expect("set_coefficient"); // Write one coefficient, (which, value) → ()
                                                                            // volatile registers only, the store command is not supported

    sensor.enable_interrupt(TMP007_SOURCE_CONVERSION_READY).expect("enable_interrupt"); // Enable interrupt source, (source) → Result<(), Tmp007Error>
                                                                            // sets the source bit in STATUS_MASK and ALRTEN
    sleep(Duration::from_secs(3));
    println!("poll 0x{:04X}", sensor.poll_interrupt().expect("poll_interrupt")); // Poll STATUS, () → u16
    sensor.disable_interrupt(TMP007_SOURCE_CONVERSION_READY).expect("disable_interrupt"); // Disable interrupt source, (source) → Result<(), Tmp007Error>

    sensor.power_down().expect("power_down");                              // Power down, () → ()
                                                                            // MOD = 0, registers keep their values
    sensor.power_up().expect("power_up");                                  // Power up, () → ()
                                                                            // MOD = 1, first result after one conversion time
    sensor.reset().expect("reset");                                        // Reset, () → Result<(), Tmp007Error>
                                                                            // RST bit, restores the power-on registers, re-checks DEVICE_ID
}
