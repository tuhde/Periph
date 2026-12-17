//! BMP085 — piezo-resistive pressure + temperature sensor (Bosch Sensortec).
//!
//! Communicates over I²C (fixed address 0x77). The compensation algorithm
//! is implemented exactly as documented in the datasheet (Figure 3).
//!
//! ## OSS constants
//!
//! Pass one of [`OSS_ULP`], [`OSS_STANDARD`], [`OSS_HIGH_RES`], or [`OSS_ULTRA_HIGH_RES`]
//! to [`Bmp085FamilyFull::new`] or [`Bmp085FamilyFull::set_oversampling`].

use crate::error::ChipError;
use embedded_hal::i2c::I2c;

use crate::connection::register;

pub(crate) const REG_ID: u8 = 0xD0;
pub(crate) const REG_CAL_START: u8 = 0xAA;
pub(crate) const REG_CAL_END: u8 = 0xBF;
pub(crate) const REG_CTRL_MEAS: u8 = 0xF4;
pub(crate) const REG_OUT_MSB: u8 = 0xF6;
pub(crate) const REG_OUT_LSB: u8 = 0xF7;
pub(crate) const REG_OUT_XLSB: u8 = 0xF8;
pub(crate) const REG_SOFT_RESET: u8 = 0xE0;

pub(crate) const CMD_TEMP: u8 = 0x2E;
pub(crate) const CMD_PRESSURE_OSS0: u8 = 0x34;
pub(crate) const CMD_PRESSURE_OSS1: u8 = 0x74;
pub(crate) const CMD_PRESSURE_OSS2: u8 = 0xB4;
pub(crate) const CMD_PRESSURE_OSS3: u8 = 0xF4;

pub(crate) const CHIP_ID: u8 = 0x55;
pub(crate) const SOFT_RESET_CMD: u8 = 0xB6;

pub(crate) const CONV_TIME_TEMP_MS: u32 = 4500;
pub(crate) const CONV_TIME_OSS0_MS: u32 = 4500;
pub(crate) const CONV_TIME_OSS1_MS: u32 = 7500;
pub(crate) const CONV_TIME_OSS2_MS: u32 = 13500;
pub(crate) const CONV_TIME_OSS3_MS: u32 = 25500;

fn delay_ms(ms: u32) {
    #[cfg(feature = "std")]
    std::thread::sleep(std::time::Duration::from_millis(ms as u64));
    #[cfg(not(feature = "std"))]
    let _ = ms;
}

/// Oversampling mode constant: Ultra Low Power (4.5 ms, oss=0).
pub const OSS_ULP: u8 = 0;
/// Oversampling mode constant: Standard (7.5 ms, oss=1).
pub const OSS_STANDARD: u8 = 1;
/// Oversampling mode constant: High Resolution (13.5 ms, oss=2).
pub const OSS_HIGH_RES: u8 = 2;
/// Oversampling mode constant: Ultra High Resolution (25.5 ms, oss=3).
pub const OSS_ULTRA_HIGH_RES: u8 = 3;

/// `CHIP` selector of [`Bmp085FamilyMinimal`] / [`Bmp085FamilyFull`] for the BMP085.
pub const CHIP_BMP085: u8 = 85;
/// `CHIP` selector of [`Bmp085FamilyMinimal`] / [`Bmp085FamilyFull`] for the BMP180.
pub const CHIP_BMP180: u8 = 180;

/// Chip name used in the calibration panic message.
const fn chip_name(chip: u8) -> &'static str {
    if chip == CHIP_BMP180 { "BMP180" } else { "BMP085" }
}

fn read_reg<I2C: I2c>(i2c: &mut I2C, addr: u8, reg: u8) -> Result<u16, I2C::Error> {
    let mut buf = [0u8; 2];
    register::read_register(i2c, addr, reg.into(), 1, &mut buf)?;
    Ok((buf[0] as u16) << 8 | buf[1] as u16)
}

fn read_reg_u8<I2C: I2c>(i2c: &mut I2C, addr: u8, reg: u8) -> Result<u8, I2C::Error> {
    let mut buf = [0u8; 1];
    register::read_register(i2c, addr, reg.into(), 1, &mut buf)?;
    Ok(buf[0])
}

fn write_reg<I2C: I2c>(i2c: &mut I2C, addr: u8, reg: u8, value: u16) -> Result<(), I2C::Error> {
    register::write_register(i2c, addr, reg.into(), 1, &[(value >> 8) as u8, (value & 0xFF) as u8])
}

fn write_reg_u8<I2C: I2c>(i2c: &mut I2C, addr: u8, reg: u8, value: u8) -> Result<(), I2C::Error> {
    register::write_register(i2c, addr, reg.into(), 1, &[value])
}

fn read_calibration<I2C: I2c>(i2c: &mut I2C, addr: u8, name: &str) -> Result<(i32,i32,i32,i32,i32,i32,i32,i32,i32,i32,i32), ChipError<I2C::Error>> {
    let mut buf = [0u8; 22];
    register::read_register(i2c, addr, REG_CAL_START.into(), 1, &mut buf)?;

    let ac1 = i16::from_be_bytes([buf[0],  buf[1]])  as i32;
    let ac2 = i16::from_be_bytes([buf[2],  buf[3]])  as i32;
    let ac3 = i16::from_be_bytes([buf[4],  buf[5]])  as i32;
    let ac4 = u16::from_be_bytes([buf[6],  buf[7]])  as i32;
    let ac5 = u16::from_be_bytes([buf[8],  buf[9]])  as i32;
    let ac6 = u16::from_be_bytes([buf[10], buf[11]]) as i32;
    let b1  = i16::from_be_bytes([buf[12], buf[13]]) as i32;
    let b2  = i16::from_be_bytes([buf[14], buf[15]]) as i32;
    let mb  = i16::from_be_bytes([buf[16], buf[17]]) as i32;
    let mc  = i16::from_be_bytes([buf[18], buf[19]]) as i32;
    let md  = i16::from_be_bytes([buf[20], buf[21]]) as i32;

    // ac4/ac5/ac6 are UNSIGNED (`as i32` from u16, not sign-extended), so a
    // raw 0xFFFF word reads back as 65535, never -1 -- checking `== -1` for
    // those three (mirroring the signed fields' check) would never catch
    // the all-ones sentinel on them.
    if ac1 == 0 || ac1 == -1 || ac2 == 0 || ac2 == -1 || ac3 == 0 || ac3 == -1
        || ac4 == 0 || ac4 == 0xFFFF || ac5 == 0 || ac5 == 0xFFFF || ac6 == 0 || ac6 == 0xFFFF
        || b1 == 0 || b1 == -1 || b2 == 0 || b2 == -1
        || mb == 0 || mb == -1 || mc == 0 || mc == -1 || md == 0 || md == -1 {
        let _ = name;
        return Err(ChipError::InvalidCalibration);
    }

    Ok((ac1, ac2, ac3, ac4, ac5, ac6, b1, b2, mb, mc, md))
}

fn compensate_temp(ut: i32, ac1: i32, ac2: i32, ac3: i32, ac5: i32, ac6: i32, mc: i32, md: i32) -> i32 {
    let x1 = ((ut - ac6) * ac5) >> 15;
    let x2 = (mc << 11) / (x1 + md);
    x1 + x2
}

fn compensate_pressure(up: i32, oss: i32, ac1: i32, ac2: i32, ac3: i32, ac4: i32, b1: i32, b2: i32, b5: i32) -> i32 {
    let b6 = b5 - 4000;
    let x1 = (b2 * ((b6 * b6) >> 12)) >> 11;
    let x2 = (ac2 * b6) >> 11;
    let x3 = x1 + x2;
    let b3 = ((((ac1 * 4) + x3) << oss) + 2) >> 2;
    let x1 = (ac3 * b6) >> 13;
    let x2 = (b1 * ((b6 * b6) >> 12)) >> 16;
    let x3 = ((x1 + x2) + 2) >> 2;
    let b4 = ((ac4 as u32 * (x3 + 32768) as u32) >> 15) as i32;
    let b7 = ((up - b3) as u32 * (50000u32 >> oss)) as i32;

    // b7 is conceptually unsigned (per the datasheet, B7 < 0x80000000 is the
    // "small" branch); doubling it as a signed i32 (`b7 * 2`) can overflow
    // i32::MAX even though the doubled value fits comfortably in u32 - cast
    // to u32 *before* multiplying, not after.
    let p = if b7 >= 0 {
        ((b7 as u32) * 2 / b4 as u32) as i32
    } else {
        ((b7 as u32 / b4 as u32) * 2) as i32
    };

    let x1 = (p >> 8) * (p >> 8);
    let x1 = (x1 * 3038) >> 16;
    let x2 = (-7357 * p) >> 16;
    p + ((x1 + x2 + 3791) >> 4)
}

/// BMP085 minimal driver — temperature (°C) and pressure (Pa).
///
/// Default OSS = 0 (Ultra Low Power, 4.5 ms conversion).
pub struct Bmp085FamilyMinimal<I2C, const CHIP: u8> {
    pub(crate) i2c: I2C,
    addr: u8,
    oss: u8,
    ac1: i32, ac2: i32, ac3: i32, ac4: i32, ac5: i32, ac6: i32,
    b1: i32, b2: i32, mb: i32, mc: i32, md: i32,
    b5: i32,
}

impl<I2C: I2c, const CHIP: u8> Bmp085FamilyMinimal<I2C, CHIP> {
    /// Create a new `Bmp085Minimal` and read calibration coefficients.
    ///
    /// # Arguments
    /// * `i2c` — Configured I²C bus implementing [`embedded_hal::i2c::I2c`].
    pub fn new(mut i2c: I2C, addr: u8) -> Result<Self, ChipError<I2C::Error>> {
        let (ac1, ac2, ac3, ac4, ac5, ac6, b1, b2, mb, mc, md) = read_calibration(&mut i2c, addr, chip_name(CHIP))?;
        Ok(Self {
            i2c, addr, oss: 0,
            ac1, ac2, ac3, ac4, ac5, ac6, b1, b2, mb, mc, md, b5: 0
        })
    }

    /// Read calibrated temperature.
    ///
    /// Returns temperature in degrees Celsius.
    pub fn temperature(&mut self) -> Result<f32, I2C::Error> {
        write_reg_u8(&mut self.i2c, self.addr, REG_CTRL_MEAS, CMD_TEMP)?;
        delay_ms(CONV_TIME_TEMP_MS);
        let mut buf = [0u8; 2];
        register::read_register(&mut self.i2c, self.addr, REG_OUT_MSB.into(), 1, &mut buf)?;
        let ut = ((buf[0] as u16) << 8 | buf[1] as u16) as i32;
        self.b5 = compensate_temp(ut, self.ac1, self.ac2, self.ac3, self.ac5, self.ac6, self.mc, self.md);
        Ok(((self.b5 + 8) >> 4) as f32 / 10.0)
    }

    /// Read calibrated pressure.
    ///
    /// Reads temperature first to refresh B5, then reads pressure.
    /// Self-contained — may be called without a prior `temperature()` call.
    ///
    /// Returns pressure in pascals.
    pub fn pressure(&mut self) -> Result<f32, I2C::Error> {
        write_reg_u8(&mut self.i2c, self.addr, REG_CTRL_MEAS, CMD_TEMP)?;
        delay_ms(CONV_TIME_TEMP_MS);
        let mut buf = [0u8; 2];
        register::read_register(&mut self.i2c, self.addr, REG_OUT_MSB.into(), 1, &mut buf)?;
        let ut = ((buf[0] as u16) << 8 | buf[1] as u16) as i32;
        self.b5 = compensate_temp(ut, self.ac1, self.ac2, self.ac3, self.ac5, self.ac6, self.mc, self.md);

        let cmd = match self.oss {
            0 => CMD_PRESSURE_OSS0,
            1 => CMD_PRESSURE_OSS1,
            2 => CMD_PRESSURE_OSS2,
            _ => CMD_PRESSURE_OSS3,
        };
        let conv_ms = match self.oss {
            0 => CONV_TIME_OSS0_MS,
            1 => CONV_TIME_OSS1_MS,
            2 => CONV_TIME_OSS2_MS,
            _ => CONV_TIME_OSS3_MS,
        };
        write_reg_u8(&mut self.i2c, self.addr, REG_CTRL_MEAS, cmd)?;
        delay_ms(conv_ms);

        let mut buf = [0u8; 3];
        register::read_register(&mut self.i2c, self.addr, REG_OUT_MSB.into(), 1, &mut buf)?;
        let up = (((buf[0] as u32) << 16 | (buf[1] as u32) << 8 | buf[2] as u32) >> (8 - self.oss as u32)) as i32;

        let p_pa = compensate_pressure(up, self.oss as i32, self.ac1, self.ac2, self.ac3, self.ac4,
            self.b1, self.b2, self.b5);
        Ok(p_pa as f32)
    }
}

/// BMP085 full driver — extends minimal with OSS control and altitude helpers.
pub struct Bmp085FamilyFull<I2C, const CHIP: u8> {
    pub(crate) inner: Bmp085FamilyMinimal<I2C, CHIP>,
}

impl<I2C: I2c, const CHIP: u8> Bmp085FamilyFull<I2C, CHIP> {
    /// Create a new `Bmp085Full`.
    ///
    /// # Arguments
    /// * `i2c` — Configured I²C bus.
    /// * `oss` — Oversampling mode 0–3 (default 0 = ULP).
    pub fn new(i2c: I2C, addr: u8, oss: u8) -> Result<Self, ChipError<I2C::Error>> {
        let mut inner = Bmp085FamilyMinimal::new(i2c, addr)?;
        inner.oss = oss & 0x03;
        Ok(Self { inner })
    }

    /// Read the current oversampling mode.
    ///
    /// Returns OSS value 0–3.
    pub fn oversampling(&self) -> u8 {
        self.inner.oss
    }

    /// Change the oversampling mode for subsequent `pressure()` calls.
    ///
    /// # Arguments
    /// * `oss` — New OSS value 0–3.
    pub fn set_oversampling(&mut self, oss: u8) {
        self.inner.oss = oss & 0x03;
    }

    /// Compute altitude above sea level from the current pressure.
    ///
    /// # Arguments
    /// * `sea_level_pa` — Reference sea-level pressure in Pa (default 101325.0).
    ///
    /// Returns altitude in metres.
    pub fn altitude(&mut self, sea_level_pa: f32) -> Result<f32, I2C::Error> {
        let p = self.inner.pressure()?;
        Ok(44330.0 * (1.0 - libm::powf(p / sea_level_pa, 1.0 / 5.255)))
    }

    /// Compute sea-level pressure for a known altitude.
    ///
    /// # Arguments
    /// * `altitude_m` — Altitude in metres.
    ///
    /// Returns sea-level pressure in Pa.
    pub fn sea_level_pressure(&mut self, altitude_m: f32) -> Result<f32, I2C::Error> {
        let p = self.inner.pressure()?;
        Ok(p / libm::powf(1.0 - altitude_m / 44330.0, 5.255))
    }

    /// Read the chip ID register.
    ///
    /// Returns chip ID; expect 0x55.
    pub fn chip_id(&mut self) -> Result<u8, I2C::Error> {
        read_reg_u8(&mut self.inner.i2c, self.inner.addr, REG_ID)
    }

    /// Perform a soft reset and re-read calibration coefficients.
    pub fn reset(&mut self) -> Result<(), ChipError<I2C::Error>> {
        write_reg_u8(&mut self.inner.i2c, self.inner.addr, REG_SOFT_RESET, SOFT_RESET_CMD)?;
        delay_ms(10);
        let (ac1, ac2, ac3, ac4, ac5, ac6, b1, b2, mb, mc, md) = read_calibration(&mut self.inner.i2c, self.inner.addr, chip_name(CHIP))?;
        self.inner.ac1 = ac1;
        self.inner.ac2 = ac2;
        self.inner.ac3 = ac3;
        self.inner.ac4 = ac4;
        self.inner.ac5 = ac5;
        self.inner.ac6 = ac6;
        self.inner.b1 = b1;
        self.inner.b2 = b2;
        self.inner.mb = mb;
        self.inner.mc = mc;
        self.inner.md = md;
        Ok(())
    }

    /// Read calibrated temperature.
    pub fn temperature(&mut self) -> Result<f32, I2C::Error> {
        self.inner.temperature()
    }

    /// Read calibrated pressure.
    pub fn pressure(&mut self) -> Result<f32, I2C::Error> {
        self.inner.pressure()
    }
}

/// BMP085 minimal driver (see [`Bmp085FamilyMinimal`]).
pub type Bmp085Minimal<I2C> = Bmp085FamilyMinimal<I2C, CHIP_BMP085>;
/// BMP085 full driver (see [`Bmp085FamilyFull`]).
pub type Bmp085Full<I2C> = Bmp085FamilyFull<I2C, CHIP_BMP085>;

#[cfg(test)]
mod tests {
    use super::*;
    use embedded_hal_mock::eh1::i2c::{Mock as I2cMock, Transaction as I2cTransaction};

    const ADDR: u8 = 0x77;

    // Datasheet worked example: AC1=408, AC2=-72,
    // AC3=-14383, AC4=32741, AC5=32757, AC6=23153, B1=6190, B2=4,
    // MB=-32768, MC=-8711, MD=2868.
    const CAL_BYTES: [u8; 22] = [
        0x01, 0x98, // AC1 = 408
        0xFF, 0xB8, // AC2 = -72
        0xC7, 0xD1, // AC3 = -14383
        0x7F, 0xE5, // AC4 = 32741
        0x7F, 0xF5, // AC5 = 32757
        0x5A, 0x71, // AC6 = 23153
        0x18, 0x2E, // B1 = 6190
        0x00, 0x04, // B2 = 4
        0x80, 0x00, // MB = -32768
        0xDD, 0xF9, // MC = -8711
        0x0B, 0x34, // MD = 2868
    ];

    fn init_transactions() -> Vec<I2cTransaction> {
        vec![I2cTransaction::write_read(ADDR, vec![REG_CAL_START], CAL_BYTES.to_vec())]
    }

    #[test]
    fn full_api() {
        let mut transactions = init_transactions();
        transactions.extend(vec![
            // temperature(): UT=0x6CFA (27898)
            I2cTransaction::write(ADDR, vec![REG_CTRL_MEAS, CMD_TEMP]),
            I2cTransaction::write_read(ADDR, vec![REG_OUT_MSB], vec![0x6C, 0xFA]),
            // pressure(): re-reads UT (2 bytes), then UP (3 bytes) from the
            // same OUT_MSB register - both reflect the same underlying bytes
            // (0x6CFA), so UT and the top 16 bits of UP are the same value
            // here; the expected p below is computed from the real
            // compensation formula with UT=UP=27898, not the datasheet's
            // (necessarily UT!=UP) worked example.
            I2cTransaction::write(ADDR, vec![REG_CTRL_MEAS, CMD_TEMP]),
            I2cTransaction::write_read(ADDR, vec![REG_OUT_MSB], vec![0x6C, 0xFA]),
            I2cTransaction::write(ADDR, vec![REG_CTRL_MEAS, CMD_PRESSURE_OSS0]),
            I2cTransaction::write_read(ADDR, vec![REG_OUT_MSB], vec![0x6C, 0xFA, 0x00]),
            // chip_id()
            I2cTransaction::write_read(ADDR, vec![REG_ID], vec![0x55]),
            // altitude(): pressure() re-reads UT/UP internally
            I2cTransaction::write(ADDR, vec![REG_CTRL_MEAS, CMD_TEMP]),
            I2cTransaction::write_read(ADDR, vec![REG_OUT_MSB], vec![0x6C, 0xFA]),
            I2cTransaction::write(ADDR, vec![REG_CTRL_MEAS, CMD_PRESSURE_OSS0]),
            I2cTransaction::write_read(ADDR, vec![REG_OUT_MSB], vec![0x6C, 0xFA, 0x00]),
            // sea_level_pressure(): pressure() re-reads UT/UP internally
            I2cTransaction::write(ADDR, vec![REG_CTRL_MEAS, CMD_TEMP]),
            I2cTransaction::write_read(ADDR, vec![REG_OUT_MSB], vec![0x6C, 0xFA]),
            I2cTransaction::write(ADDR, vec![REG_CTRL_MEAS, CMD_PRESSURE_OSS0]),
            I2cTransaction::write_read(ADDR, vec![REG_OUT_MSB], vec![0x6C, 0xFA, 0x00]),
            // reset(): soft-reset write, then re-read calibration
            I2cTransaction::write(ADDR, vec![REG_SOFT_RESET, SOFT_RESET_CMD]),
            I2cTransaction::write_read(ADDR, vec![REG_CAL_START], CAL_BYTES.to_vec()),
        ]);
        let i2c = I2cMock::new(&transactions);

        let mut sensor = Bmp085Full::new(i2c, ADDR, 0).expect("init");

        assert_eq!(sensor.temperature().unwrap(), 15.0);
        // Pressure in Pa for BMP085 (not hPa like BMP180)
        assert!((sensor.pressure().unwrap() - 82080.0).abs() < 1.0);
        assert_eq!(sensor.chip_id().unwrap(), 0x55);

        assert_eq!(sensor.oversampling(), 0);
        sensor.set_oversampling(OSS_STANDARD);
        assert_eq!(sensor.oversampling(), 1);
        sensor.set_oversampling(0);

        let alt = sensor.altitude(101325.0).unwrap();
        assert!((alt - 1741.7604174).abs() < 0.5, "altitude = {}", alt);

        let slp = sensor.sea_level_pressure(100.0).unwrap();
        assert!((slp - 83059.9010429).abs() < 0.5, "sea_level_pressure = {}", slp);

        sensor.reset().unwrap();

        sensor.inner.i2c.done();
    }

    #[test]
    fn calibration_rejects_all_ffff() {
        let transactions = vec![I2cTransaction::write_read(ADDR, vec![REG_CAL_START], vec![0xFFu8; 22])];
        let i2c = I2cMock::new(&transactions);
        assert!(matches!(Bmp085Full::new(i2c.clone(), ADDR, 0), Err(ChipError::InvalidCalibration)));
        i2c.clone().done();
    }

    #[test]
    fn calibration_rejects_unsigned_field_ffff_regression() {
        // Regression: ac4/ac5/ac6 are read as unsigned (`u16 as i32`), so a
        // raw 0xFFFF word becomes 65535, never -1 -- the buggy check
        // compared them against -1 (mirroring the signed fields) and never
        // caught this. Only AC5 is the sentinel here; every other word is
        // a valid datasheet worked-example value.
        let mut bytes = CAL_BYTES.to_vec();
        bytes[8] = 0xFF; // AC5 MSB
        bytes[9] = 0xFF; // AC5 LSB -> raw 0xFFFF -> unsigned 65535
        let transactions = vec![I2cTransaction::write_read(ADDR, vec![REG_CAL_START], bytes)];
        let i2c = I2cMock::new(&transactions);
        assert!(matches!(Bmp085Full::new(i2c.clone(), ADDR, 0), Err(ChipError::InvalidCalibration)));
        i2c.clone().done();
    }
}