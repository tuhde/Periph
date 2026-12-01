// Complete example: exercise every method of Veml6075Full — UV index and raw
// channels, compensation channels, irradiance, integration time, dynamic
// setting, shutdown, active force, coefficients and device ID.

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::light::{Veml6075Full, VEML6075_I2C_ADDRESS};
use std::thread::sleep;
use std::time::Duration;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut sensor = Veml6075Full::new(dev, Delay, VEML6075_I2C_ADDRESS);   // Create VEML6075 Full driver, (i2c, delay, addr=0x10)
    sensor.init().expect("init");                                           // Run initialization sequence, () → ()
    // checks ID 0x0026 (mask 0x0FFF), 100 ms, continuous, powered on

    println!("id 0x{:04X}", sensor.device_id().unwrap());                   // Read the ID register, () → u16
    // low byte 0x26 for the VEML6075
    println!("{:?}", sensor.read().unwrap());                               // Read UV, () → Veml6075Reading
    // raw UVA/UVB counts and the compensated UV index
    println!("uva {}", sensor.read_uva().unwrap());                         // Read raw UVA, () → u16 counts
    // UVA_DATA, 0–65535
    println!("uvb {}", sensor.read_uvb().unwrap());                         // Read raw UVB, () → u16 counts
    // UVB_DATA, 0–65535
    println!("comp {:?}", sensor.read_comp().unwrap());                     // Read compensation, () → (u16, u16)
    // (uvcomp1, uvcomp2): visible and infrared response
    println!("{:?}", sensor.read_all().unwrap());                           // Read all channels, () → Veml6075Channels
    // the four raw counts
    println!("uv index {:.2}", sensor.read_uv_index().unwrap());            // Read UV index, () → f32
    // visible/IR contribution subtracted
    println!("uva {:.4} W/m²", sensor.read_uva_irradiance().unwrap());      // Read UVA irradiance, () → f32 W/m²
    // 0.93 counts per µW/cm² at 50 ms, uncompensated
    println!("uvb {:.4} W/m²", sensor.read_uvb_irradiance().unwrap());      // Read UVB irradiance, () → f32 W/m²
    // 2.1 counts per µW/cm² at 50 ms, uncompensated

    sensor.set_integration_time(200).unwrap();                              // Integration time, (milliseconds 50/100/200/400/800) → ()
    // longer = more counts per µW/cm²; InvalidArgument for other values
    println!("integration {} ms", sensor.get_integration_time().unwrap());  // Integration time, () → u16 ms
    // read back from UV_CONF
    sensor.set_high_dynamic(true).unwrap();                                 // Dynamic setting, (on) → ()
    // HD = 1 extends the range
    sensor.set_high_dynamic(false).unwrap();                                // Dynamic setting, (on) → ()
    // back to the normal dynamic setting
    sleep(Duration::from_millis(250));

    sensor.shutdown().unwrap();                                             // Shut down, () → ()
    // SD = 1, 0.8 µA, last results kept
    sensor.power_on().unwrap();                                             // Power on, () → ()
    // SD = 0; wait one integration time
    sleep(Duration::from_millis(250));

    sensor.set_active_force(true).unwrap();                                 // Active-force mode, (on) → ()
    // measure only on trigger
    println!("{:?}", sensor.trigger().unwrap());                            // Trigger, () → Veml6075Channels
    // one measurement, waits one integration time
    sensor.set_active_force(false).unwrap();                                // Active-force mode, (on) → ()
    // back to continuous measurement

    sensor.set_compensation_coefficients(2.22, 1.33, 2.95, 1.74, 0.001461, 0.002591);
    // UV-index coefficients, (a, b, c, d, uva_response, uvb_response) → ()
    // defaults for the open-air sensor at 100 ms
}
