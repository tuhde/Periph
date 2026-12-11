//! VCNL4040 — proximity sensor with ambient light sensor (Vishay Semiconductors).
//!
//! Combines a proximity sensor (PS, 12- or 16-bit output, internal 940 nm
//! IRED driven at 50–200 mA, cancellation, sunlight cancellation, smart
//! persistence, multi-pulse, active-force mode), a 16-bit ambient-light sensor
//! (ALS, 0.0125–0.1 lx/count) and a white channel. ALS and PS share the
//! open-drain INT pin with independent thresholds; a logic-output mode turns
//! INT into a close/away output. The I²C address is fixed at 0x60.
//!
//! Every command code selects a 16-bit register transferred low byte first;
//! the low and high byte of 0x03 and 0x04 hold unrelated settings, so every
//! field change reads the whole word, modifies the field and writes it back.
//!
//! The VCNL4040 shares its register protocol with the VCNL4200 and reuses that
//! driver ([`super::vcnl4200`]) with its own register addresses, value tables
//! and defaults; only sunlight cancellation and the white-channel switch are
//! VCNL4040-specific.
//!
//! Interrupt delivery is left to the application (an INT pin edge or a timer):
//! [`Vcnl4040Full::poll_interrupt`] reads and clears the pending flags.

use embedded_hal::delay::DelayNs;
use embedded_hal::i2c::I2c;

use super::vcnl4200::{Chip, Vcnl4200Error, Vcnl4x00Full, Vcnl4x00Minimal, CHIP_VCNL4040};

/// 7-bit I²C address (fixed).
pub const VCNL4040_I2C_ADDRESS: u8 = 0x60;
/// Value of the ID register.
pub const VCNL4040_DEVICE_ID: u16 = 0x0186;

/// Interrupt source: PS dropped below PS_THDL (away).
pub const VCNL4040_SOURCE_PS_AWAY: u8 = 0x01;
/// Interrupt source: PS rose above PS_THDH (close).
pub const VCNL4040_SOURCE_PS_CLOSE: u8 = 0x02;
/// Interrupt source: ALS above ALS_THDH.
pub const VCNL4040_SOURCE_ALS_HIGH: u8 = 0x10;
/// Interrupt source: ALS below ALS_THDL.
pub const VCNL4040_SOURCE_ALS_LOW: u8 = 0x20;
/// INT_FLAG bit: the PS entered protection mode.
pub const VCNL4040_FLAG_PROTECTION: u8 = 0x40;

const REG_PS_CONF3_MS: u8 = 0x04;
const PS_SC_EN: u16 = 0x0001;
const WHITE_EN: u16 = 0x8000; // active low: 0 = white channel enabled

const ALS_IT_MS: [u16; 4] = [80, 160, 320, 640];
// Read from a static table: the Xtensa LLVM backend cannot lower a select between float constants.
static ALS_SENSITIVITY: [f32; 4] = [0.1, 0.05, 0.025, 0.0125];
// PS_IT in half units of T: 1, 1.5, 2, 2.5, 3, 3.5, 4, 8 T.
const PS_IT_HALF_T: [u8; 8] = [2, 3, 4, 5, 6, 7, 8, 16];

pub(crate) static VCNL4040: Chip = Chip {
    device_id: VCNL4040_DEVICE_ID,
    device_id_mask: 0xFFFF,
    reg_int_flag: 0x0B,
    reg_id: 0x0C,
    // Minimal defaults: ALS 80 ms on; PS duty 1/160, 1T, on, 16 bit; white off, 50 mA.
    defaults: [0x0000, 0x0880, 0x8000],
    als_it_ms: ALS_IT_MS,
    als_sensitivity: [0.1, 0.05, 0.025, 0.0125],
    ps_duty: [40, 80, 160, 320],
    ps_it_half_t: &PS_IT_HALF_T,
    ps_ms: 0x4000,
    // First ALS result after power-on (80 ms integration + margin).
    init_wait_ms: 100,
    // One active-force PS cycle; the datasheet gives no bound, 20 ms covers 8T x 8 pulses.
    trigger_wait_ms: 20,
};

/// Errors of the VCNL4040 driver (shared with the VCNL4200).
pub type Vcnl4040Error<E> = Vcnl4200Error<E>;

fn index_of<T: PartialEq>(table: &[T], value: T) -> Option<u16> {
    table.iter().position(|v| *v == value).map(|i| i as u16)
}

/// ALS resolution of an integration time in lx per count (0.1, 0.05, 0.025,
/// 0.0125); `None` unless `milliseconds` is 80, 160, 320 or 640.
pub fn als_sensitivity(milliseconds: u16) -> Option<f32> {
    index_of(&ALS_IT_MS, milliseconds).map(|i| ALS_SENSITIVITY[i as usize])
}

/// Maximum ALS detection range of an integration time in lx (65535 counts ×
/// the sensitivity: 6553.5 … 819.2); `None` for an invalid time.
pub fn als_max_range(milliseconds: u16) -> Option<f32> {
    als_sensitivity(milliseconds).map(|s| 65535.0 * s)
}

/// VCNL4040 proximity and ambient light sensor — minimal interface.
///
/// Verifies the device ID, powers on the ALS (80 ms, 0.1 lx/count) and the
/// PS (16 bit, duty 1/160, 1T, 50 mA, white channel off) and waits for the
/// first ALS result.
pub type Vcnl4040Minimal<I2C, D> = Vcnl4x00Minimal<I2C, D, CHIP_VCNL4040>;

/// VCNL4040 full interface — extends Minimal with the raw ALS and white
/// channels, ALS and PS configuration, thresholds, cancellation, active-force
/// and logic-output modes, power control, status and interrupt control.
pub type Vcnl4040Full<I2C, D> = Vcnl4x00Full<I2C, D, CHIP_VCNL4040>;

impl<I2C: I2c, D: DelayNs> Vcnl4040Full<I2C, D> {
    /// Enable or disable sunlight cancellation (PS_SC_EN).
    pub fn set_ps_sunlight_cancel(&mut self, on: bool) -> Result<(), I2C::Error> {
        self.set_bit(REG_PS_CONF3_MS, PS_SC_EN, on)
    }

    /// Enable or disable the white channel (WHITE_EN is active low: `true` writes 0).
    pub fn set_white_channel(&mut self, on: bool) -> Result<(), I2C::Error> {
        self.set_bit(REG_PS_CONF3_MS, WHITE_EN, !on)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use embedded_hal_mock::eh1::delay::NoopDelay;
    use embedded_hal_mock::eh1::i2c::{Mock as I2cMock, Transaction as T};

    const ADDR: u8 = VCNL4040_I2C_ADDRESS;

    fn w(cmd: u8, value: u16) -> T {
        let b = value.to_le_bytes();
        T::write(ADDR, vec![cmd, b[0], b[1]])
    }

    fn r(cmd: u8, value: u16) -> T {
        T::write_read(ADDR, vec![cmd], value.to_le_bytes().to_vec())
    }

    fn init_t() -> Vec<T> {
        vec![r(0x0C, 0x0186), w(0x00, 0x0000), w(0x03, 0x0880), w(0x04, 0x8000)]
    }

    fn full(extra: Vec<T>) -> (I2cMock, Vcnl4040Full<I2cMock, NoopDelay>) {
        let mut t = init_t();
        t.extend(extra);
        let i2c = I2cMock::new(&t);
        let mut chip = Vcnl4040Full::new(i2c.clone(), NoopDelay::new(), ADDR);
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
        let mut i2c = I2cMock::new(&[r(0x0C, 0x0000)]);
        let mut chip = Vcnl4040Minimal::new(i2c.clone(), NoopDelay::new(), ADDR);
        assert!(matches!(chip.init(), Err(Vcnl4040Error::DeviceId(0))));
        i2c.done();
    }

    #[test]
    fn data_conversion() {
        let (mut i2c, mut chip) = full(vec![r(0x08, 0x1234), r(0x09, 1000), r(0x09, 1000), r(0x0A, 777)]);
        assert_eq!(chip.read_proximity().unwrap(), 0x1234);
        assert!(near(chip.read_lux().unwrap(), 100.0));
        assert_eq!(chip.read_als().unwrap(), 1000);
        assert_eq!(chip.read_white().unwrap(), 777);
        assert!(near(als_sensitivity(640).unwrap(), 0.0125));
        assert!(near(als_max_range(80).unwrap(), 6553.5));
        assert!(als_sensitivity(100).is_none());
        i2c.done();
    }

    #[test]
    fn als_conf_fields() {
        let (mut i2c, mut chip) = full(vec![
            r(0x00, 0x000E), w(0x00, 0x008E),
            r(0x00, 0x008E),
            r(0x09, 4000),
            r(0x00, 0x008E), w(0x00, 0x0086),
            r(0x00, 0x0086), w(0x00, 0x0087),
            r(0x00, 0x0087), w(0x00, 0x0086),
            w(0x02, 100), w(0x01, 50000),
            r(0x02, 100), r(0x01, 50000),
        ]);
        chip.set_als_integration_time(320).unwrap();
        assert_eq!(chip.get_als_integration_time().unwrap(), 320);
        assert!(near(chip.read_lux().unwrap(), 100.0));
        chip.set_als_persistence(2).unwrap();
        chip.als_disable().unwrap();
        chip.als_enable().unwrap();
        assert!(matches!(chip.set_als_integration_time(100), Err(Vcnl4040Error::InvalidArgument)));
        assert!(matches!(chip.set_als_persistence(3), Err(Vcnl4040Error::InvalidArgument)));
        chip.set_als_thresholds(100, 50000).unwrap();
        assert_eq!(chip.get_als_thresholds().unwrap(), (100, 50000));
        i2c.done();
    }

    #[test]
    fn ps_conf12_fields() {
        let (mut i2c, mut chip) = full(vec![
            r(0x03, 0x0B3E), w(0x03, 0x0BFE),
            r(0x03, 0x0BFE), w(0x03, 0x0BF2),
            r(0x03, 0x0BF2), w(0x03, 0x0BFE),
            r(0x03, 0x0BFE), w(0x03, 0x0BDE),
            r(0x03, 0x0BDE), w(0x03, 0x03DE),
            r(0x03, 0x03DE), w(0x03, 0x0BDE),
            r(0x03, 0x0BDE), w(0x03, 0x0BDF),
            r(0x03, 0x0BDF), w(0x03, 0x0BDE),
        ]);
        chip.set_ps_duty(320).unwrap();
        chip.set_ps_integration_time(1.5).unwrap();
        chip.set_ps_integration_time(8.0).unwrap();
        chip.set_ps_persistence(2).unwrap();
        chip.set_ps_resolution(12).unwrap();
        chip.set_ps_resolution(16).unwrap();
        chip.ps_disable().unwrap();
        chip.ps_enable().unwrap();
        assert!(chip.set_ps_duty(100).is_err());
        assert!(chip.set_ps_integration_time(5.0).is_err());
        assert!(chip.set_ps_integration_time(1.25).is_err());
        assert!(chip.set_ps_persistence(5).is_err());
        assert!(chip.set_ps_resolution(14).is_err());
        i2c.done();
    }

    #[test]
    fn ps_conf3_ms_fields() {
        let (mut i2c, mut chip) = full(vec![
            r(0x04, 0x8719), w(0x04, 0x8779),
            r(0x04, 0x8779), w(0x04, 0x8179),
            r(0x04, 0x8179), w(0x04, 0x0179),
            r(0x04, 0x0179), w(0x04, 0x8179),
            r(0x04, 0x8179), w(0x04, 0x8178),
            r(0x04, 0x8178), w(0x04, 0x8168),
            r(0x04, 0x8168), w(0x04, 0x8160),
            r(0x04, 0x8160), w(0x04, 0xC160),
            r(0x04, 0xC160), w(0x04, 0x8160),
        ]);
        chip.set_ps_multi_pulse(8).unwrap();
        chip.set_led_current(75).unwrap();
        chip.set_white_channel(true).unwrap();
        chip.set_white_channel(false).unwrap();
        chip.set_ps_sunlight_cancel(false).unwrap();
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
            r(0x04, 0x8008), w(0x04, 0x800C),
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
            r(0x03, 0x0880), w(0x03, 0x0080),
            w(0x06, 0), w(0x07, 4095),
            w(0x05, 0xABCD),
        ]);
        chip.set_ps_thresholds(300, 60000).unwrap();
        assert_eq!(chip.get_ps_thresholds().unwrap(), (300, 60000));
        chip.set_ps_resolution(12).unwrap();
        assert!(matches!(chip.set_ps_thresholds(0, 4096), Err(Vcnl4040Error::InvalidArgument)));
        chip.set_ps_thresholds(0, 4095).unwrap();
        chip.set_ps_cancellation(0xABCD).unwrap();
        i2c.done();
    }

    #[test]
    fn identity_and_status() {
        let (mut i2c, mut chip) = full(vec![r(0x0C, 0x0186), r(0x0B, 0x7300), r(0x0B, 0x0200)]);
        assert_eq!(chip.device_id().unwrap(), 0x0186);
        assert_eq!(chip.status().unwrap(), 0x73);
        assert_eq!(chip.poll_interrupt().unwrap(), 0x02);
        i2c.done();
    }

    #[test]
    fn interrupt_enable_disable() {
        let (mut i2c, mut chip) = full(vec![
            r(0x00, 0x0040), w(0x00, 0x0042),
            r(0x03, 0x0880), w(0x03, 0x0980),
            r(0x03, 0x0980), w(0x03, 0x0B80),
            r(0x03, 0x0B80), w(0x03, 0x0A80),
            r(0x00, 0x0042), w(0x00, 0x0040), r(0x03, 0x0A80), w(0x03, 0x0880),
            r(0x04, 0x8000), w(0x04, 0xC000),
            r(0x03, 0x0880), w(0x03, 0x0980),
        ]);
        chip.enable_interrupt(VCNL4040_SOURCE_ALS_HIGH).unwrap();
        chip.enable_interrupt(VCNL4040_SOURCE_PS_CLOSE).unwrap();
        chip.enable_interrupt(VCNL4040_SOURCE_PS_AWAY).unwrap();
        chip.disable_interrupt(VCNL4040_SOURCE_PS_CLOSE).unwrap();
        chip.disable_interrupt(VCNL4040_SOURCE_ALS_LOW | VCNL4040_SOURCE_PS_AWAY).unwrap();
        assert!(matches!(chip.enable_interrupt(0x04), Err(Vcnl4040Error::InvalidArgument)));
        assert!(matches!(chip.enable_interrupt(0), Err(Vcnl4040Error::InvalidArgument)));
        chip.set_ps_logic_output(true).unwrap();
        assert!(matches!(chip.enable_interrupt(VCNL4040_SOURCE_ALS_LOW), Err(Vcnl4040Error::LogicOutputMode)));
        chip.enable_interrupt(VCNL4040_SOURCE_PS_CLOSE).unwrap();
        i2c.done();
    }
}
