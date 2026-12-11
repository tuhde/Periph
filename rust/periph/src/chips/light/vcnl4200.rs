//! VCNL4200 — long-distance proximity and ambient light sensor (Vishay Semiconductors).
//!
//! Combines a long-distance proximity sensor (PS, 12- or 16-bit output,
//! external 940 nm IRED driven by the on-chip current sink at 50–200 mA,
//! cancellation, sunlight cancellation and protection, smart persistence,
//! multi-pulse, active-force mode), a 16-bit ambient-light sensor (ALS,
//! 0.003–0.024 lx/count) and a white channel. ALS and PS share the
//! open-drain INT pin with independent thresholds; a logic-output mode turns
//! INT into a close/away output. The I²C address is fixed at 0x51.
//!
//! Every command code selects a 16-bit register transferred low byte first;
//! the low and high byte of 0x00, 0x03 and 0x04 hold unrelated settings, so
//! every field change reads the whole word, modifies the field and writes it
//! back (the reserved high byte of 0x00 stays at 0x01).
//!
//! Interrupt delivery is left to the application (an INT pin edge or a timer):
//! [`Vcnl4200Full::poll_interrupt`] reads and clears the pending flags.

use embedded_hal::delay::DelayNs;
use embedded_hal::i2c::I2c;

use crate::connection::register;

/// 7-bit I²C address (fixed).
pub const VCNL4200_I2C_ADDRESS: u8 = 0x51;
/// Value of the ID register after [`VCNL4200_DEVICE_ID_MASK`].
pub const VCNL4200_DEVICE_ID: u16 = 0x1058;
/// Mask applied to the ID register before the check (drops the version code).
pub const VCNL4200_DEVICE_ID_MASK: u16 = 0xF0FF;

/// Interrupt source: PS dropped below PS_THDL (away).
pub const VCNL4200_SOURCE_PS_AWAY: u8 = 0x01;
/// Interrupt source: PS rose above PS_THDH (close).
pub const VCNL4200_SOURCE_PS_CLOSE: u8 = 0x02;
/// Interrupt source: ALS above ALS_THDH.
pub const VCNL4200_SOURCE_ALS_HIGH: u8 = 0x10;
/// Interrupt source: ALS below ALS_THDL.
pub const VCNL4200_SOURCE_ALS_LOW: u8 = 0x20;
/// INT_FLAG bit: the PS entered sunlight protection.
pub const VCNL4200_FLAG_SUNLIGHT_PROTECT: u8 = 0x40;
/// INT_FLAG bit: the PS code saturated.
pub const VCNL4200_FLAG_PS_SATURATED: u8 = 0x80;

const SOURCES_ALS: u8 = VCNL4200_SOURCE_ALS_HIGH | VCNL4200_SOURCE_ALS_LOW;
const SOURCES_PS: u8 = VCNL4200_SOURCE_PS_AWAY | VCNL4200_SOURCE_PS_CLOSE;

const REG_ALS_CONF: u8 = 0x00;
const REG_ALS_THDH: u8 = 0x01;
const REG_ALS_THDL: u8 = 0x02;
const REG_PS_CONF12: u8 = 0x03;
const REG_PS_CONF3_MS: u8 = 0x04;
const REG_PS_CANC: u8 = 0x05;
const REG_PS_THDL: u8 = 0x06;
const REG_PS_THDH: u8 = 0x07;
const REG_PS_DATA: u8 = 0x08;
const REG_ALS_DATA: u8 = 0x09;
const REG_WHITE_DATA: u8 = 0x0A;
const REG_INT_FLAG: u8 = 0x0D;
const REG_ID: u8 = 0x0E;

const ALS_IT_MASK: u16 = 0x00C0;
const ALS_INT_SWITCH: u16 = 0x0020;
const ALS_PERS_MASK: u16 = 0x000C;
const ALS_INT_EN: u16 = 0x0002;
const ALS_SD: u16 = 0x0001;
const PS_DUTY_MASK: u16 = 0x00C0;
const PS_PERS_MASK: u16 = 0x0030;
const PS_IT_MASK: u16 = 0x000E;
const PS_SD: u16 = 0x0001;
const PS_HD: u16 = 0x0800;
const PS_INT_CLOSE: u16 = 0x0100;
const PS_INT_AWAY: u16 = 0x0200;
const PS_MPS_MASK: u16 = 0x0060;
const PS_SMART_PERS: u16 = 0x0010;
const PS_AF: u16 = 0x0008;
const PS_TRIG: u16 = 0x0004;
const PS_SC_ADV: u16 = 0x0002;
const PS_SC_EN: u16 = 0x0001;
const PS_MS: u16 = 0x2000;
const PS_SP: u16 = 0x1000;
const PS_SPO: u16 = 0x0800;
const LED_I_MASK: u16 = 0x0700;

// Minimal defaults: ALS 50 ms on (reserved high byte 0x01); PS duty 1/160,
// 1T, on, 16 bit; 50 mA.
const DEFAULT_ALS_CONF: u16 = 0x0100;
const DEFAULT_PS_CONF12: u16 = 0x0800;
const DEFAULT_PS_CONF3_MS: u16 = 0x0000;

const ALS_IT_MS: [u16; 4] = [50, 100, 200, 400];
// Read from static tables: the Xtensa LLVM backend cannot lower a select between float constants.
static ALS_SENSITIVITY: [f32; 4] = [0.024, 0.012, 0.006, 0.003];
static ALS_MAX_RANGE: [f32; 4] = [1573.0, 786.0, 393.0, 197.0];
const ALS_PERS: [u8; 4] = [1, 2, 4, 8];
const PS_DUTY: [u16; 4] = [160, 320, 640, 1280];
// PS_IT in half units of T: 1, 1.5, 2, 4, 8, 9 T.
const PS_IT_HALF_T: [u8; 6] = [2, 3, 4, 8, 16, 18];
const PS_MPS: [u8; 4] = [1, 2, 4, 8];
const LED_MA: [u8; 8] = [50, 75, 100, 120, 140, 160, 180, 200];

// First ALS result after power-on (50 ms integration + margin).
const INIT_WAIT_MS: u32 = 60;
// One active-force PS cycle; the datasheet gives no bound, 30 ms covers 9T x 8 pulses.
const TRIGGER_WAIT_MS: u32 = 30;

/// Errors of the VCNL4200 driver.
#[derive(Debug)]
pub enum Vcnl4200Error<E> {
    /// Bus error.
    I2c(E),
    /// The ID register did not read the chip's ID during `init` (the value read): VCNL4200
    /// 0x1058 (mask 0xF0FF), VCNL4040 0x0186.
    DeviceId(u16),
    /// An argument was out of range.
    InvalidArgument,
    /// ALS interrupts were requested while the logic-output mode is on.
    LogicOutputMode,
}

impl<E> From<E> for Vcnl4200Error<E> {
    fn from(e: E) -> Self {
        Vcnl4200Error::I2c(e)
    }
}

/// Chip selector of [`Vcnl4x00Minimal`] / [`Vcnl4x00Full`] for the VCNL4200.
pub const CHIP_VCNL4200: u16 = 4200;
/// Chip selector of [`Vcnl4x00Minimal`] / [`Vcnl4x00Full`] for the VCNL4040.
pub const CHIP_VCNL4040: u16 = 4040;

/// What differs between the VCNL4200 and the VCNL4040 (vcnl4040.rs), which
/// otherwise share this driver.
pub(crate) struct Chip {
    pub(crate) device_id: u16,
    pub(crate) device_id_mask: u16,
    pub(crate) reg_int_flag: u8,
    pub(crate) reg_id: u8,
    /// Minimal defaults of ALS_CONF, PS_CONF1/2 and PS_CONF3/PS_MS.
    pub(crate) defaults: [u16; 3],
    pub(crate) als_it_ms: [u16; 4],
    pub(crate) als_sensitivity: [f32; 4],
    pub(crate) ps_duty: [u16; 4],
    /// PS_IT code -> integration time in half T.
    pub(crate) ps_it_half_t: &'static [u8],
    pub(crate) ps_ms: u16,
    pub(crate) init_wait_ms: u32,
    pub(crate) trigger_wait_ms: u32,
}

static VCNL4200: Chip = Chip {
    device_id: VCNL4200_DEVICE_ID,
    device_id_mask: VCNL4200_DEVICE_ID_MASK,
    reg_int_flag: REG_INT_FLAG,
    reg_id: REG_ID,
    defaults: [DEFAULT_ALS_CONF, DEFAULT_PS_CONF12, DEFAULT_PS_CONF3_MS],
    als_it_ms: ALS_IT_MS,
    als_sensitivity: ALS_SENSITIVITY,
    ps_duty: PS_DUTY,
    ps_it_half_t: &PS_IT_HALF_T,
    ps_ms: PS_MS,
    init_wait_ms: INIT_WAIT_MS,
    trigger_wait_ms: TRIGGER_WAIT_MS,
};

fn chip<const CHIP: u16>() -> &'static Chip {
    if CHIP == CHIP_VCNL4040 {
        &super::vcnl4040::VCNL4040
    } else {
        &VCNL4200
    }
}

fn index_of<T: PartialEq>(table: &[T], value: T) -> Option<u16> {
    table.iter().position(|v| *v == value).map(|i| i as u16)
}

/// ALS resolution of an integration time in lx per count (0.024, 0.012,
/// 0.006, 0.003); `None` unless `milliseconds` is 50, 100, 200 or 400.
pub fn als_sensitivity(milliseconds: u16) -> Option<f32> {
    index_of(&ALS_IT_MS, milliseconds).map(|i| ALS_SENSITIVITY[i as usize])
}

/// Maximum ALS detection range of an integration time in lx (datasheet
/// values 1573, 786, 393, 197); `None` for an invalid time.
pub fn als_max_range(milliseconds: u16) -> Option<f32> {
    index_of(&ALS_IT_MS, milliseconds).map(|i| ALS_MAX_RANGE[i as usize])
}

/// VCNL4200 long-distance proximity and ambient light sensor — minimal interface.
///
/// Verifies the device ID, powers on the ALS (50 ms, 0.024 lx/count) and the
/// PS (16 bit, duty 1/160, 1T, 50 mA) and waits for the first ALS result.
pub type Vcnl4200Minimal<I2C, D> = Vcnl4x00Minimal<I2C, D, CHIP_VCNL4200>;

/// Minimal interface shared by the VCNL4200 ([`CHIP_VCNL4200`]) and the VCNL4040
/// ([`CHIP_VCNL4040`]). Use the [`Vcnl4200Minimal`] or
/// [`Vcnl4040Minimal`](super::vcnl4040::Vcnl4040Minimal) alias.
pub struct Vcnl4x00Minimal<I2C, D, const CHIP: u16> {
    i2c: I2C,
    delay: D,
    addr: u8,
    als_it_ms: u16,
    ps_bits: u8,
}

impl<I2C: I2c, D: DelayNs, const CHIP: u16> Vcnl4x00Minimal<I2C, D, CHIP> {
    /// Create the driver; no bus traffic until [`init`](Self::init).
    ///
    /// * `delay` — Delay provider for the power-on and trigger waits.
    pub fn new(i2c: I2C, delay: D, addr: u8) -> Self {
        Self { i2c, delay, addr, als_it_ms: chip::<CHIP>().als_it_ms[0], ps_bits: 16 }
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        (self.i2c, self.delay)
    }

    fn read_word(&mut self, cmd: u8) -> Result<u16, I2C::Error> {
        let mut buf = [0u8; 2];
        register::read_register(&mut self.i2c, self.addr, cmd.into(), 1, &mut buf)?;
        Ok(u16::from_le_bytes(buf))
    }

    fn write_word(&mut self, cmd: u8, value: u16) -> Result<(), I2C::Error> {
        register::write_register(&mut self.i2c, self.addr, cmd.into(), 1, &value.to_le_bytes())
    }

    /// Check ID & 0xF0FF = 0x1058, write ALS_CONF ← 0x0100, PS_CONF1/2 ← 0x0800
    /// and PS_CONF3/PS_MS ← 0x0000, then wait 60 ms for the first ALS result.
    ///
    /// Returns [`Vcnl4200Error::DeviceId`] for another ID.
    pub fn init(&mut self) -> Result<(), Vcnl4200Error<I2C::Error>> {
        let c = chip::<CHIP>();
        let id = self.read_word(c.reg_id)?;
        if id & c.device_id_mask != c.device_id {
            return Err(Vcnl4200Error::DeviceId(id));
        }
        self.als_it_ms = c.als_it_ms[0];
        self.ps_bits = 16;
        self.write_word(REG_ALS_CONF, c.defaults[0])?;
        self.write_word(REG_PS_CONF12, c.defaults[1])?;
        self.write_word(REG_PS_CONF3_MS, c.defaults[2])?;
        self.delay.delay_ms(c.init_wait_ms);
        Ok(())
    }

    /// Read PS_DATA: proximity counts (0–65535, 0–4095 at 12 bit); larger = closer.
    pub fn read_proximity(&mut self) -> Result<u16, I2C::Error> {
        self.read_word(REG_PS_DATA)
    }

    /// Read the ambient light in lx: ALS_DATA × the sensitivity of the current
    /// integration time (0.024 lx/count at the 50 ms default).
    pub fn read_lux(&mut self) -> Result<f32, I2C::Error> {
        let counts = self.read_word(REG_ALS_DATA)?;
        let c = chip::<CHIP>();
        let i = index_of(&c.als_it_ms, self.als_it_ms).unwrap_or(0) as usize;
        Ok(counts as f32 * c.als_sensitivity[i])
    }
}

/// VCNL4200 full interface — extends Minimal with the raw ALS and white
/// channels, ALS and PS configuration, thresholds, cancellation, active-force
/// and logic-output modes, power control, status and interrupt control.
pub type Vcnl4200Full<I2C, D> = Vcnl4x00Full<I2C, D, CHIP_VCNL4200>;

/// Full interface shared by the VCNL4200 and the VCNL4040; see [`Vcnl4x00Minimal`].
pub struct Vcnl4x00Full<I2C, D, const CHIP: u16> {
    inner: Vcnl4x00Minimal<I2C, D, CHIP>,
    logic_output: bool,
}

impl<I2C: I2c, D: DelayNs, const CHIP: u16> Vcnl4x00Full<I2C, D, CHIP> {
    /// Create the driver; no bus traffic until [`init`](Self::init).
    pub fn new(i2c: I2C, delay: D, addr: u8) -> Self {
        Self { inner: Vcnl4x00Minimal::new(i2c, delay, addr), logic_output: false }
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        self.inner.release()
    }

    /// Run the initialization sequence (see [`Vcnl4200Minimal::init`]).
    pub fn init(&mut self) -> Result<(), Vcnl4200Error<I2C::Error>> {
        self.logic_output = false;
        self.inner.init()
    }

    /// Read the proximity counts (see [`Vcnl4200Minimal::read_proximity`]).
    pub fn read_proximity(&mut self) -> Result<u16, I2C::Error> {
        self.inner.read_proximity()
    }

    /// Read the ambient light in lx (see [`Vcnl4200Minimal::read_lux`]).
    pub fn read_lux(&mut self) -> Result<f32, I2C::Error> {
        self.inner.read_lux()
    }

    pub(crate) fn update(&mut self, cmd: u8, mask: u16, value: u16) -> Result<(), I2C::Error> {
        let word = self.inner.read_word(cmd)?;
        self.inner.write_word(cmd, (word & !mask) | (value & mask))
    }

    pub(crate) fn set_bit(&mut self, cmd: u8, bit: u16, on: bool) -> Result<(), I2C::Error> {
        self.update(cmd, bit, if on { bit } else { 0 })
    }

    /// Read the raw ALS output (ALS_DATA, 0–65535 counts).
    pub fn read_als(&mut self) -> Result<u16, I2C::Error> {
        self.inner.read_word(REG_ALS_DATA)
    }

    /// Read the raw white-channel output (WHITE_DATA, 0–65535 counts).
    pub fn read_white(&mut self) -> Result<u16, I2C::Error> {
        self.inner.read_word(REG_WHITE_DATA)
    }

    /// Set the ALS integration time (ALS_IT): 50, 100, 200 or 400 ms.
    pub fn set_als_integration_time(&mut self, milliseconds: u16) -> Result<(), Vcnl4200Error<I2C::Error>> {
        let code = index_of(&chip::<CHIP>().als_it_ms, milliseconds).ok_or(Vcnl4200Error::InvalidArgument)?;
        self.update(REG_ALS_CONF, ALS_IT_MASK, code << 6)?;
        self.inner.als_it_ms = milliseconds;
        Ok(())
    }

    /// Read the ALS integration time in ms (50, 100, 200 or 400).
    pub fn get_als_integration_time(&mut self) -> Result<u16, I2C::Error> {
        let word = self.inner.read_word(REG_ALS_CONF)?;
        self.inner.als_it_ms = chip::<CHIP>().als_it_ms[((word & ALS_IT_MASK) >> 6) as usize];
        Ok(self.inner.als_it_ms)
    }

    /// Set how many consecutive out-of-window ALS results raise the interrupt
    /// (ALS_PERS): 1, 2, 4 or 8.
    pub fn set_als_persistence(&mut self, count: u8) -> Result<(), Vcnl4200Error<I2C::Error>> {
        let code = index_of(&ALS_PERS, count).ok_or(Vcnl4200Error::InvalidArgument)?;
        Ok(self.update(REG_ALS_CONF, ALS_PERS_MASK, code << 2)?)
    }

    /// Power on the ALS (ALS_SD = 0).
    pub fn als_enable(&mut self) -> Result<(), I2C::Error> {
        self.set_bit(REG_ALS_CONF, ALS_SD, false)
    }

    /// Shut down the ALS (ALS_SD = 1).
    pub fn als_disable(&mut self) -> Result<(), I2C::Error> {
        self.set_bit(REG_ALS_CONF, ALS_SD, true)
    }

    /// Set the ALS interrupt window in counts (counts = lux / sensitivity).
    pub fn set_als_thresholds(&mut self, low: u16, high: u16) -> Result<(), I2C::Error> {
        self.inner.write_word(REG_ALS_THDL, low)?;
        self.inner.write_word(REG_ALS_THDH, high)
    }

    /// Read the ALS interrupt window: `(low, high)` counts.
    pub fn get_als_thresholds(&mut self) -> Result<(u16, u16), I2C::Error> {
        Ok((self.inner.read_word(REG_ALS_THDL)?, self.inner.read_word(REG_ALS_THDH)?))
    }

    /// Power on the PS (PS_SD = 0).
    pub fn ps_enable(&mut self) -> Result<(), I2C::Error> {
        self.set_bit(REG_PS_CONF12, PS_SD, false)
    }

    /// Shut down the PS (PS_SD = 1).
    pub fn ps_disable(&mut self) -> Result<(), I2C::Error> {
        self.set_bit(REG_PS_CONF12, PS_SD, true)
    }

    /// Select a 12- or 16-bit PS output (PS_HD); set it before the thresholds.
    pub fn set_ps_resolution(&mut self, bits: u8) -> Result<(), Vcnl4200Error<I2C::Error>> {
        if bits != 12 && bits != 16 {
            return Err(Vcnl4200Error::InvalidArgument);
        }
        self.set_bit(REG_PS_CONF12, PS_HD, bits == 16)?;
        self.inner.ps_bits = bits;
        Ok(())
    }

    /// Set the IRED on/off duty ratio to 1/`ratio` (PS_DUTY): 160, 320, 640 or 1280.
    pub fn set_ps_duty(&mut self, ratio: u16) -> Result<(), Vcnl4200Error<I2C::Error>> {
        let code = index_of(&chip::<CHIP>().ps_duty, ratio).ok_or(Vcnl4200Error::InvalidArgument)?;
        Ok(self.update(REG_PS_CONF12, PS_DUTY_MASK, code << 6)?)
    }

    /// Set the PS integration time in units of T (PS_IT): 1, 1.5, 2, 4, 8 or 9.
    pub fn set_ps_integration_time(&mut self, t: f32) -> Result<(), Vcnl4200Error<I2C::Error>> {
        let half = t * 2.0;
        if half != (half as u8) as f32 {
            return Err(Vcnl4200Error::InvalidArgument);
        }
        let code = index_of(chip::<CHIP>().ps_it_half_t, half as u8).ok_or(Vcnl4200Error::InvalidArgument)?;
        Ok(self.update(REG_PS_CONF12, PS_IT_MASK, code << 1)?)
    }

    /// Set how many consecutive PS hits raise the interrupt (PS_PERS): 1–4.
    pub fn set_ps_persistence(&mut self, count: u8) -> Result<(), Vcnl4200Error<I2C::Error>> {
        if !(1..=4).contains(&count) {
            return Err(Vcnl4200Error::InvalidArgument);
        }
        Ok(self.update(REG_PS_CONF12, PS_PERS_MASK, ((count - 1) as u16) << 4)?)
    }

    /// Set the IRED pulses per PS measurement (PS_MPS): 1, 2, 4 or 8.
    pub fn set_ps_multi_pulse(&mut self, count: u8) -> Result<(), Vcnl4200Error<I2C::Error>> {
        let code = index_of(&PS_MPS, count).ok_or(Vcnl4200Error::InvalidArgument)?;
        Ok(self.update(REG_PS_CONF3_MS, PS_MPS_MASK, code << 5)?)
    }

    /// Set the IRED pulse current (LED_I): 50, 75, 100, 120, 140, 160, 180 or 200 mA.
    pub fn set_led_current(&mut self, milliamperes: u8) -> Result<(), Vcnl4200Error<I2C::Error>> {
        let code = index_of(&LED_MA, milliamperes).ok_or(Vcnl4200Error::InvalidArgument)?;
        Ok(self.update(REG_PS_CONF3_MS, LED_I_MASK, code << 8)?)
    }

    /// Set the PS interrupt window in counts: `low` = PS_THDL (away), `high` =
    /// PS_THDH (close). Values above 4095 are rejected at 12 bit.
    pub fn set_ps_thresholds(&mut self, low: u16, high: u16) -> Result<(), Vcnl4200Error<I2C::Error>> {
        let limit: u16 = if self.inner.ps_bits == 12 { 4095 } else { 65535 };
        if low > limit || high > limit {
            return Err(Vcnl4200Error::InvalidArgument);
        }
        self.inner.write_word(REG_PS_THDL, low)?;
        Ok(self.inner.write_word(REG_PS_THDH, high)?)
    }

    /// Read the PS interrupt window: `(low, high)` counts.
    pub fn get_ps_thresholds(&mut self) -> Result<(u16, u16), I2C::Error> {
        Ok((self.inner.read_word(REG_PS_THDL)?, self.inner.read_word(REG_PS_THDH)?))
    }

    /// Set the PS cancellation level subtracted from every result (PS_CANC);
    /// calibrate it with no target in front of the sensor.
    pub fn set_ps_cancellation(&mut self, level: u16) -> Result<(), I2C::Error> {
        self.inner.write_word(REG_PS_CANC, level)
    }

    /// Enable or disable smart persistence (PS_SMART_PERS).
    pub fn set_ps_smart_persistence(&mut self, on: bool) -> Result<(), I2C::Error> {
        self.set_bit(REG_PS_CONF3_MS, PS_SMART_PERS, on)
    }

    /// Enable or disable active-force mode (PS_AF); the PS then measures only
    /// on [`trigger_ps`](Self::trigger_ps).
    pub fn set_ps_active_force(&mut self, on: bool) -> Result<(), I2C::Error> {
        self.set_bit(REG_PS_CONF3_MS, PS_AF, on)
    }

    /// Trigger one PS measurement in active-force mode: writes PS_TRIG
    /// (self-clearing), waits 30 ms and reads PS_DATA.
    pub fn trigger_ps(&mut self) -> Result<u16, I2C::Error> {
        self.set_bit(REG_PS_CONF3_MS, PS_TRIG, true)?;
        self.inner.delay.delay_ms(chip::<CHIP>().trigger_wait_ms);
        self.inner.read_word(REG_PS_DATA)
    }

    /// Switch INT between interrupt and proximity logic output (PS_MS). In
    /// logic-output mode INT is low while a target is close and high once it
    /// is away; it cannot signal ALS interrupts then.
    pub fn set_ps_logic_output(&mut self, on: bool) -> Result<(), I2C::Error> {
        self.set_bit(REG_PS_CONF3_MS, chip::<CHIP>().ps_ms, on)?;
        self.logic_output = on;
        Ok(())
    }

    /// Read the ID register (0x1058; bits 11:8 hold the version code).
    pub fn device_id(&mut self) -> Result<u16, I2C::Error> {
        self.inner.read_word(chip::<CHIP>().reg_id)
    }

    /// Read and clear the interrupt flags: INT_FLAG high byte (`SOURCE_*`
    /// bits, [`VCNL4200_FLAG_SUNLIGHT_PROTECT`] and [`VCNL4200_FLAG_PS_SATURATED`]).
    pub fn status(&mut self) -> Result<u8, I2C::Error> {
        Ok((self.inner.read_word(chip::<CHIP>().reg_int_flag)? >> 8) as u8)
    }

    fn set_sources(&mut self, source: u8, on: bool) -> Result<(), Vcnl4200Error<I2C::Error>> {
        if source == 0 || source & !(SOURCES_ALS | SOURCES_PS) != 0 {
            return Err(Vcnl4200Error::InvalidArgument);
        }
        if on && source & SOURCES_ALS != 0 && self.logic_output {
            return Err(Vcnl4200Error::LogicOutputMode);
        }
        if source & SOURCES_ALS != 0 {
            self.set_bit(REG_ALS_CONF, ALS_INT_EN, on)?;
        }
        let mut bits = 0u16;
        if source & VCNL4200_SOURCE_PS_CLOSE != 0 {
            bits |= PS_INT_CLOSE;
        }
        if source & VCNL4200_SOURCE_PS_AWAY != 0 {
            bits |= PS_INT_AWAY;
        }
        if bits != 0 {
            self.update(REG_PS_CONF12, bits, if on { bits } else { 0 })?;
        }
        Ok(())
    }

    /// Enable interrupt sources (OR of `VCNL4200_SOURCE_*`). Either ALS
    /// source sets ALS_INT_EN (both); the PS sources set the PS_INT bits.
    /// Returns [`Vcnl4200Error::LogicOutputMode`] for ALS sources while the
    /// logic-output mode is on.
    pub fn enable_interrupt(&mut self, source: u8) -> Result<(), Vcnl4200Error<I2C::Error>> {
        self.set_sources(source, true)
    }

    /// Disable interrupt sources (OR of `VCNL4200_SOURCE_*`); either ALS
    /// source clears ALS_INT_EN (both).
    pub fn disable_interrupt(&mut self, source: u8) -> Result<(), Vcnl4200Error<I2C::Error>> {
        self.set_sources(source, false)
    }

    /// Read and clear INT_FLAG: the pending `SOURCE_*` / `FLAG_*` bits (0 if none).
    pub fn poll_interrupt(&mut self) -> Result<u8, I2C::Error> {
        self.status()
    }
}

impl<I2C: I2c, D: DelayNs> Vcnl4200Full<I2C, D> {
    /// Select the channel that drives the ALS interrupt (ALS_INT_SWITCH):
    /// `true` = white channel, `false` = ALS channel.
    pub fn set_als_interrupt_channel(&mut self, white: bool) -> Result<(), I2C::Error> {
        self.set_bit(REG_ALS_CONF, ALS_INT_SWITCH, white)
    }


    /// Configure sunlight cancellation and protection in one write:
    /// `cancel` = PS_SC_EN, `double_immunity` = PS_SC_ADV (2 × typical
    /// immunity), `capability_1_5x` = PS_SP (1.5 × typical capability),
    /// `output_ff` = PS_SPO (PS output 0xFF instead of 0x00 in protection).
    pub fn set_ps_sunlight(
        &mut self,
        cancel: bool,
        double_immunity: bool,
        capability_1_5x: bool,
        output_ff: bool,
    ) -> Result<(), I2C::Error> {
        let mut bits = 0u16;
        if cancel {
            bits |= PS_SC_EN;
        }
        if double_immunity {
            bits |= PS_SC_ADV;
        }
        if capability_1_5x {
            bits |= PS_SP;
        }
        if output_ff {
            bits |= PS_SPO;
        }
        self.update(REG_PS_CONF3_MS, PS_SC_EN | PS_SC_ADV | PS_SP | PS_SPO, bits)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use embedded_hal_mock::eh1::delay::NoopDelay;
    use embedded_hal_mock::eh1::i2c::{Mock as I2cMock, Transaction as T};

    const ADDR: u8 = VCNL4200_I2C_ADDRESS;

    fn w(cmd: u8, value: u16) -> T {
        let b = value.to_le_bytes();
        T::write(ADDR, vec![cmd, b[0], b[1]])
    }

    fn r(cmd: u8, value: u16) -> T {
        T::write_read(ADDR, vec![cmd], value.to_le_bytes().to_vec())
    }

    fn init_t() -> Vec<T> {
        vec![r(0x0E, 0x1058), w(0x00, 0x0100), w(0x03, 0x0800), w(0x04, 0x0000)]
    }

    fn full(extra: Vec<T>) -> (I2cMock, Vcnl4200Full<I2cMock, NoopDelay>) {
        let mut t = init_t();
        t.extend(extra);
        let i2c = I2cMock::new(&t);
        let mut chip = Vcnl4200Full::new(i2c.clone(), NoopDelay::new(), ADDR);
        chip.init().unwrap();
        (i2c, chip)
    }

    fn near(a: f32, b: f32) -> bool {
        (a - b).abs() <= 1e-4 * b.abs().max(1.0)
    }

    #[test]
    fn init_sequence() {
        let (mut i2c, _chip) = full(vec![]);
        i2c.done();
    }

    #[test]
    fn init_rejects_bad_id() {
        let mut i2c = I2cMock::new(&[r(0x0E, 0x0186)]);
        let mut chip = Vcnl4200Minimal::new(i2c.clone(), NoopDelay::new(), ADDR);
        assert!(matches!(chip.init(), Err(Vcnl4200Error::DeviceId(0x0186))));
        i2c.done();
    }

    #[test]
    fn init_accepts_version_code() {
        let mut i2c = I2cMock::new(&[r(0x0E, 0x1358), w(0x00, 0x0100), w(0x03, 0x0800), w(0x04, 0x0000)]);
        let mut chip = Vcnl4200Minimal::new(i2c.clone(), NoopDelay::new(), ADDR);
        chip.init().unwrap();
        i2c.done();
    }

    #[test]
    fn data_conversion() {
        let (mut i2c, mut chip) = full(vec![r(0x08, 0x1234), r(0x09, 1000), r(0x09, 1000), r(0x0A, 777)]);
        assert_eq!(chip.read_proximity().unwrap(), 0x1234);
        assert!(near(chip.read_lux().unwrap(), 24.0));
        assert_eq!(chip.read_als().unwrap(), 1000);
        assert_eq!(chip.read_white().unwrap(), 777);
        assert!(near(als_sensitivity(400).unwrap(), 0.003));
        assert!(near(als_max_range(50).unwrap(), 1573.0));
        assert!(near(als_max_range(400).unwrap(), 197.0));
        assert!(als_sensitivity(80).is_none());
        assert!(als_max_range(80).is_none());
        i2c.done();
    }

    #[test]
    fn als_conf_fields() {
        let (mut i2c, mut chip) = full(vec![
            r(0x00, 0x012E), w(0x00, 0x01AE),
            r(0x00, 0x01AE),
            r(0x09, 4000),
            r(0x00, 0x01AE), w(0x00, 0x01A6),
            r(0x00, 0x01A6), w(0x00, 0x01A7),
            r(0x00, 0x01A7), w(0x00, 0x01A6),
            r(0x00, 0x01A6), w(0x00, 0x0186),
            r(0x00, 0x0186), w(0x00, 0x01A6),
            w(0x02, 100), w(0x01, 50000),
            r(0x02, 100), r(0x01, 50000),
        ]);
        chip.set_als_integration_time(200).unwrap();
        assert_eq!(chip.get_als_integration_time().unwrap(), 200);
        assert!(near(chip.read_lux().unwrap(), 24.0));
        chip.set_als_persistence(2).unwrap();
        chip.als_disable().unwrap();
        chip.als_enable().unwrap();
        chip.set_als_interrupt_channel(false).unwrap();
        chip.set_als_interrupt_channel(true).unwrap();
        assert!(matches!(chip.set_als_integration_time(80), Err(Vcnl4200Error::InvalidArgument)));
        assert!(matches!(chip.set_als_persistence(3), Err(Vcnl4200Error::InvalidArgument)));
        chip.set_als_thresholds(100, 50000).unwrap();
        assert_eq!(chip.get_als_thresholds().unwrap(), (100, 50000));
        i2c.done();
    }

    #[test]
    fn ps_conf12_fields() {
        let (mut i2c, mut chip) = full(vec![
            r(0x03, 0x0B3A), w(0x03, 0x0BFA),
            r(0x03, 0x0BFA), w(0x03, 0x0BF2),
            r(0x03, 0x0BF2), w(0x03, 0x0BFA),
            r(0x03, 0x0BFA), w(0x03, 0x0BDA),
            r(0x03, 0x0BDA), w(0x03, 0x03DA),
            r(0x03, 0x03DA), w(0x03, 0x0BDA),
            r(0x03, 0x0BDA), w(0x03, 0x0BDB),
            r(0x03, 0x0BDB), w(0x03, 0x0BDA),
        ]);
        chip.set_ps_duty(1280).unwrap();
        chip.set_ps_integration_time(1.5).unwrap();
        chip.set_ps_integration_time(9.0).unwrap();
        chip.set_ps_persistence(2).unwrap();
        chip.set_ps_resolution(12).unwrap();
        chip.set_ps_resolution(16).unwrap();
        chip.ps_disable().unwrap();
        chip.ps_enable().unwrap();
        assert!(chip.set_ps_duty(40).is_err());
        assert!(chip.set_ps_integration_time(2.5).is_err());
        assert!(chip.set_ps_integration_time(1.25).is_err());
        assert!(chip.set_ps_persistence(5).is_err());
        assert!(chip.set_ps_resolution(14).is_err());
        i2c.done();
    }

    #[test]
    fn ps_conf3_ms_fields() {
        let (mut i2c, mut chip) = full(vec![
            r(0x04, 0x1F1B), w(0x04, 0x1F7B),
            r(0x04, 0x1F7B), w(0x04, 0x197B),
            r(0x04, 0x197B), w(0x04, 0x0178),
            r(0x04, 0x0178), w(0x04, 0x197B),
            r(0x04, 0x197B), w(0x04, 0x0979),
            r(0x04, 0x0979), w(0x04, 0x0969),
            r(0x04, 0x0969), w(0x04, 0x0961),
            r(0x04, 0x0961), w(0x04, 0x2961),
            r(0x04, 0x2961), w(0x04, 0x0961),
        ]);
        chip.set_ps_multi_pulse(8).unwrap();
        chip.set_led_current(75).unwrap();
        chip.set_ps_sunlight(false, false, false, false).unwrap();
        chip.set_ps_sunlight(true, true, true, true).unwrap();
        chip.set_ps_sunlight(true, false, false, true).unwrap();
        chip.set_ps_smart_persistence(false).unwrap();
        chip.set_ps_active_force(false).unwrap();
        chip.set_ps_logic_output(true).unwrap();
        chip.set_ps_logic_output(false).unwrap();
        assert!(chip.set_ps_multi_pulse(3).is_err());
        assert!(chip.set_led_current(60).is_err());
        i2c.done();
    }

    #[test]
    fn active_force_trigger() {
        let (mut i2c, mut chip) = full(vec![
            r(0x04, 0x0008), w(0x04, 0x000C),
            r(0x08, 4321),
        ]);
        assert_eq!(chip.trigger_ps().unwrap(), 4321);
        i2c.done();
    }

    #[test]
    fn ps_thresholds_and_cancellation() {
        let (mut i2c, mut chip) = full(vec![
            w(0x06, 300), w(0x07, 60000),
            r(0x06, 300), r(0x07, 60000),
            r(0x03, 0x0800), w(0x03, 0x0000),
            w(0x06, 0), w(0x07, 4095),
            w(0x05, 0xABCD),
        ]);
        chip.set_ps_thresholds(300, 60000).unwrap();
        assert_eq!(chip.get_ps_thresholds().unwrap(), (300, 60000));
        chip.set_ps_resolution(12).unwrap();
        assert!(matches!(chip.set_ps_thresholds(0, 4096), Err(Vcnl4200Error::InvalidArgument)));
        chip.set_ps_thresholds(0, 4095).unwrap();
        chip.set_ps_cancellation(0xABCD).unwrap();
        i2c.done();
    }

    #[test]
    fn identity_and_status() {
        let (mut i2c, mut chip) = full(vec![r(0x0E, 0x1058), r(0x0D, 0xF300), r(0x0D, 0x0200)]);
        assert_eq!(chip.device_id().unwrap(), 0x1058);
        assert_eq!(chip.status().unwrap(), 0xF3);
        assert_eq!(VCNL4200_FLAG_PS_SATURATED | VCNL4200_FLAG_SUNLIGHT_PROTECT, 0xC0);
        assert_eq!(chip.poll_interrupt().unwrap(), 0x02);
        i2c.done();
    }

    #[test]
    fn interrupt_enable_disable() {
        let (mut i2c, mut chip) = full(vec![
            r(0x00, 0x0140), w(0x00, 0x0142),
            r(0x03, 0x0800), w(0x03, 0x0900),
            r(0x03, 0x0900), w(0x03, 0x0B00),
            r(0x03, 0x0B00), w(0x03, 0x0A00),
            r(0x00, 0x0142), w(0x00, 0x0140), r(0x03, 0x0A00), w(0x03, 0x0800),
            r(0x04, 0x0000), w(0x04, 0x2000),
            r(0x03, 0x0800), w(0x03, 0x0900),
        ]);
        chip.enable_interrupt(VCNL4200_SOURCE_ALS_HIGH).unwrap();
        chip.enable_interrupt(VCNL4200_SOURCE_PS_CLOSE).unwrap();
        chip.enable_interrupt(VCNL4200_SOURCE_PS_AWAY).unwrap();
        chip.disable_interrupt(VCNL4200_SOURCE_PS_CLOSE).unwrap();
        chip.disable_interrupt(VCNL4200_SOURCE_ALS_LOW | VCNL4200_SOURCE_PS_AWAY).unwrap();
        assert!(matches!(chip.enable_interrupt(0x04), Err(Vcnl4200Error::InvalidArgument)));
        assert!(matches!(chip.enable_interrupt(0), Err(Vcnl4200Error::InvalidArgument)));
        chip.set_ps_logic_output(true).unwrap();
        assert!(matches!(chip.enable_interrupt(VCNL4200_SOURCE_ALS_LOW), Err(Vcnl4200Error::LogicOutputMode)));
        chip.enable_interrupt(VCNL4200_SOURCE_PS_CLOSE).unwrap();
        i2c.done();
    }
}
