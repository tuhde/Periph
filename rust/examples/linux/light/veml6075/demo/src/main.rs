// Demo: UV-index monitor. Prints the device ID and settings, reads UVA, UVB,
// the compensation channels and the UV index every second for 20 s with a
// risk band, steps through the integration times 50–800 ms, toggles the
// high-dynamic setting, shows shutdown and wake-up, takes on-demand
// measurements in active-force mode, prints the UVA/UVB irradiance in W/m²
// and overrides the UV-index coefficients.

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::light::{Veml6075Full, VEML6075_I2C_ADDRESS};
use std::thread::sleep;
use std::time::Duration;

fn risk_band(uv_index: f32) -> &'static str {
    if uv_index < 3.0 {
        "low"
    } else if uv_index < 6.0 {
        "moderate"
    } else if uv_index < 8.0 {
        "high"
    } else if uv_index < 11.0 {
        "very high"
    } else {
        "extreme"
    }
}

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut sensor = Veml6075Full::new(dev, Delay, VEML6075_I2C_ADDRESS);   // Create VEML6075 Full driver, (i2c, delay, addr=0x10)
    sensor.init().expect("init");                                           // Run initialization sequence, () → ()

    println!("ID 0x{:04X}", sensor.device_id().unwrap());                   // Read the ID register, () → u16
    println!("integration {} ms", sensor.get_integration_time().unwrap());  // Integration time, () → u16 ms

    // --- UV-index monitor ---
    // Take the sensor outside or hold it under a UV lamp: UVA and UVB rise
    // with the UV light, the compensation channels follow visible and
    // infrared light and are subtracted before the UV index is computed.
    for _ in 0..20 {
        let r = sensor.read().unwrap();                                     // Read UV, () → Veml6075Reading
        let (comp1, comp2) = sensor.read_comp().unwrap();                   // Read compensation, () → (u16, u16)
        println!("UVA {:5}  UVB {:5}  comp {:5} {:5}  UV index {:5.2} ({})",
                 r.uva, r.uvb, comp1, comp2, r.uv_index, risk_band(r.uv_index));
        sleep(Duration::from_millis(1000));
    }

    // --- Integration times ---
    // The counts scale with the integration time; the UV index stays the
    // same because the driver scales the responses with it.
    for ms in [50u16, 100, 200, 400, 800] {
        sensor.set_integration_time(ms).unwrap();                           // Integration time, (milliseconds) → ()
        sleep(Duration::from_millis(u64::from(ms) * 6 / 5));
        let all = sensor.read_all().unwrap();                               // Read all channels, () → Veml6075Channels
        let uv_index = sensor.read_uv_index().unwrap();                     // Read UV index, () → f32
        println!("{:3} ms: UVA {:5}  UVB {:5}  UV index {:5.2}", ms, all.uva, all.uvb, uv_index);
    }
    sensor.set_integration_time(100).unwrap();

    // --- Dynamic setting ---
    // The high dynamic setting extends the range for bright sunlight.
    for hd in [true, false] {
        sensor.set_high_dynamic(hd).unwrap();                               // Dynamic setting, (on) → ()
        sleep(Duration::from_millis(150));
        println!("HD {}: UVA {:5}  UVB {:5}", hd,
                 sensor.read_uva().unwrap(),                                // Read raw UVA, () → u16 counts
                 sensor.read_uvb().unwrap());                               // Read raw UVB, () → u16 counts
    }

    // --- Shutdown and wake-up ---
    // In shutdown the sensor draws 0.8 µA and keeps the last results.
    sensor.shutdown().unwrap();                                             // Shut down, () → ()
    println!("shut down, last UVA {}", sensor.read_uva().unwrap());
    sleep(Duration::from_millis(1000));
    sensor.power_on().unwrap();                                             // Power on, () → ()
    sleep(Duration::from_millis(150));
    println!("awake, UVA {}", sensor.read_uva().unwrap());

    // --- Active force ---
    // In active-force mode the sensor measures only when triggered, which
    // saves power between readings.
    sensor.set_active_force(true).unwrap();                                 // Active-force mode, (on) → ()
    for _ in 0..3 {
        println!("triggered {:?}", sensor.trigger().unwrap());              // Trigger, () → Veml6075Channels
        sleep(Duration::from_millis(1000));
    }
    sensor.set_active_force(false).unwrap();                                // Active-force mode, (on) → ()
    sleep(Duration::from_millis(150));

    // --- Irradiance ---
    println!("UVA {:.4} W/m²  UVB {:.4} W/m²",
             sensor.read_uva_irradiance().unwrap(),                         // Read UVA irradiance, () → f32 W/m²
             sensor.read_uvb_irradiance().unwrap());                        // Read UVB irradiance, () → f32 W/m²

    // --- Coefficients ---
    // A cover glass changes the coefficients; calibrate against a reference
    // meter and set your own.
    println!("default UV index {:.2}", sensor.read_uv_index().unwrap());
    sensor.set_compensation_coefficients(2.0, 1.2, 2.7, 1.6, 0.0016, 0.0028);  // UV-index coefficients, (a, b, c, d, uva_response, uvb_response) → ()
    println!("custom UV index {:.2}", sensor.read_uv_index().unwrap());
}
