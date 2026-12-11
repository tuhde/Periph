//! LPS33HW — water-resistant MEMS absolute pressure sensor (STMicroelectronics).
//!
//! Communicates over I²C (address 0x5C / 0x5D) or SPI. Pressure output is a
//! 24-bit two's complement signed integer; temperature is 16-bit two's
//! complement. Conversions:
//!
//! - `pressure_Pa = raw_pressure × 100 / 4096`
//! - `temperature_C = raw_temperature / 100`
//!
//! Auto-increment (IF_ADD_INC=1, default) is used to burst-read PRESS_OUT_XL
//! through TEMP_OUT_H (5 bytes) in one transaction. With BDU=1 the output
//! register latch only releases after PRESS_OUT_H has been read, so reading
//! the burst sequence releases the latch correctly.
//!
//! ## Constants
//!
//! Output data rate: [`ODR_POWER_DOWN`], [`ODR_1_HZ`], [`ODR_10_HZ`],
//! [`ODR_25_HZ`], [`ODR_50_HZ`], [`ODR_75_HZ`]
//! FIFO modes: [`FIFO_MODE_BYPASS`], [`FIFO_MODE_FIFO`], [`FIFO_MODE_STREAM`],
//! [`FIFO_MODE_STREAM_TO_FIFO`], [`FIFO_MODE_BYPASS_TO_STREAM`],
//! [`FIFO_MODE_DYNAMIC_STREAM`], [`FIFO_MODE_BYPASS_TO_FIFO`]
//! INT_DRDY signal: [`INT_S_DATA_SIGNALS`], [`INT_S_PRESSURE_HIGH`],
//! [`INT_S_PRESSURE_LOW`], [`INT_S_PRESSURE_BOTH`]
//! Status flags: [`STATUS_P_DA`], [`STATUS_T_DA`], [`STATUS_P_OR`],
//! [`STATUS_T_OR`]
//!
//! The LPS33HW is register- and wire-compatible with the LPS22HB, so this module
//! re-exports the [`lps22hb`](super::lps22hb) driver under the LPS33HW names
//! (type aliases) and adds nothing else.

use super::lps22hb::{Lps22hbError, Lps22hbFull, Lps22hbMinimal};

pub use super::lps22hb::{
    FIFO_MODE_BYPASS, FIFO_MODE_BYPASS_TO_FIFO, FIFO_MODE_BYPASS_TO_STREAM, FIFO_MODE_DYNAMIC_STREAM,
    FIFO_MODE_FIFO, FIFO_MODE_STREAM, FIFO_MODE_STREAM_TO_FIFO, INT_S_DATA_SIGNALS, INT_S_PRESSURE_BOTH,
    INT_S_PRESSURE_HIGH, INT_S_PRESSURE_LOW, LPFP_BW_ODR_20, LPFP_BW_ODR_9, ODR_10_HZ, ODR_1_HZ, ODR_25_HZ,
    ODR_50_HZ, ODR_75_HZ, ODR_POWER_DOWN, STATUS_P_DA_FLAG, STATUS_P_OR_FLAG, STATUS_T_DA_FLAG,
    STATUS_T_OR_FLAG,
};

/// Error type for [`Lps33hwMinimal`] / [`Lps33hwFull`] construction (alias of [`Lps22hbError`]).
pub type Lps33hwError<E> = Lps22hbError<E>;

/// LPS33HW minimal driver — pressure (Pa) and temperature (°C). Alias of [`Lps22hbMinimal`].
///
/// Default: ODR = 1 Hz, BDU = 1, EN_LPFP = 0, IF_ADD_INC = 1.
pub type Lps33hwMinimal<I2C> = Lps22hbMinimal<I2C>;

/// LPS33HW full driver — alias of [`Lps22hbFull`] (configuration, one-shot, FIFO,
/// interrupts, AUTOZERO/AUTORIFP, reset, reboot, pressure offset).
pub type Lps33hwFull<I2C> = Lps22hbFull<I2C>;

#[cfg(test)]
mod tests {
    use super::*;
    use crate::chips::pressure::lps22hb::*;
    use embedded_hal_mock::eh1::i2c::{Mock as I2cMock, Transaction as I2cTransaction};

    const ADDR: u8 = 0x5C;

    fn init_transactions() -> Vec<I2cTransaction> {
        vec![
            // Minimal::new(): WHO_AM_I read.
            I2cTransaction::write_read(ADDR, vec![REG_WHO_AM_I], vec![CHIP_ID]),
            // SWRESET write, then restore IF_ADD_INC=1, then default CTRL_REG1.
            I2cTransaction::write(ADDR, vec![REG_CTRL_REG2, CTRL_REG2_RESET]),
            I2cTransaction::write(ADDR, vec![REG_CTRL_REG2, CTRL_REG2_DEFAULT]),
            I2cTransaction::write(ADDR, vec![REG_CTRL_REG1, CTRL_REG1_DEFAULT]),
        ]
    }

    #[test]
    fn minimal_temperature_and_pressure() {
        // STATUS returns P_DA | T_DA immediately so read_press_temp() doesn't
        // loop. The burst returns pressure=100 Pa and temperature = 25 °C.
        // raw_pressure = 4096 = 0x001000 -> [XL=0x00, L=0x10, H=0x00]
        // raw_temperature = 2500 = 0x09C4 -> [L=0xC4, H=0x09]
        let mut transactions = init_transactions();
        transactions.extend(vec![
            // pressure()
            I2cTransaction::write_read(ADDR, vec![REG_STATUS], vec![STATUS_P_DA_BIT | STATUS_T_DA_BIT]),
            I2cTransaction::write_read(ADDR, vec![REG_PRESS_XL],
                vec![0x00, 0x10, 0x00, 0xC4, 0x09]),
            // temperature() re-issues the same burst
            I2cTransaction::write_read(ADDR, vec![REG_STATUS], vec![STATUS_P_DA_BIT | STATUS_T_DA_BIT]),
            I2cTransaction::write_read(ADDR, vec![REG_PRESS_XL],
                vec![0x00, 0x10, 0x00, 0xC4, 0x09]),
        ]);
        let i2c = I2cMock::new(&transactions);

        let mut chip = Lps33hwMinimal::new(i2c, ADDR).expect("init");
        let p = chip.pressure().expect("pressure");
        assert!((p - 100.0).abs() < 1e-3, "pressure = {}", p);
        let t = chip.temperature().expect("temperature");
        assert!((t - 25.0).abs() < 1e-3, "temperature = {}", t);
        chip.i2c.done();
    }

    #[test]
    fn full_api() {
        let mut transactions = init_transactions();
        transactions.extend(vec![
            // configure(odr=2, bdu=true, en_lpfp=true, lpfp_cfg=1, lc_en=false, sim=false):
            //   ctrl1 = (2<<4)|(1<<3)|(1<<2)|(1<<1)|0 = 0x2E
            //   res_conf = (current & 0xFE) | 0 = 0x00
            I2cTransaction::write(ADDR, vec![REG_CTRL_REG1, 0x2E]),
            I2cTransaction::write_read(ADDR, vec![REG_RES_CONF], vec![0x00]),
            I2cTransaction::write(ADDR, vec![REG_RES_CONF, 0x00]),
            // one_shot():
            //   ctrl2 (current default 0x10) | 0x01 = 0x11
            //   status read returns 0x03, satisfying P_DA|T_DA on the first
            //   poll iteration, then bursts PRESS_XL..TEMP_OUT_H.
            I2cTransaction::write_read(ADDR, vec![REG_CTRL_REG2], vec![0x10]),
            I2cTransaction::write(ADDR, vec![REG_CTRL_REG2, 0x11]),
            I2cTransaction::write_read(ADDR, vec![REG_STATUS], vec![0x03]),
            I2cTransaction::write_read(ADDR, vec![REG_PRESS_XL],
                vec![0x00, 0x10, 0x00, 0xC4, 0x09]),
            // status()
            I2cTransaction::write_read(ADDR, vec![REG_STATUS], vec![0x03]),
            // interrupt_status()
            I2cTransaction::write_read(ADDR, vec![REG_INT_SOURCE], vec![0x04]),
            // reset():
            //   SWRESET write, then poll loop reads ctrl_reg2 (returns 0x00),
            //   then IF_ADD_INC=1, then default CTRL_REG1.
            I2cTransaction::write(ADDR, vec![REG_CTRL_REG2, CTRL_REG2_RESET]),
            I2cTransaction::write_read(ADDR, vec![REG_CTRL_REG2], vec![0x00]),
            I2cTransaction::write(ADDR, vec![REG_CTRL_REG2, CTRL_REG2_DEFAULT]),
            I2cTransaction::write(ADDR, vec![REG_CTRL_REG1, CTRL_REG1_DEFAULT]),
            // reboot(): BOOT write, then poll loop reads int_source (returns 0x00)
            I2cTransaction::write(ADDR, vec![REG_CTRL_REG2, 0x80]),
            I2cTransaction::write_read(ADDR, vec![REG_INT_SOURCE], vec![0x00]),
            // set_pressure_offset(offset_hPa=16.0):
            //   raw = 16 * 16 = 256 = 0x0100 -> RPDS_L=0x00, RPDS_H=0x01
            I2cTransaction::write(ADDR, vec![REG_RPDS_L, 0x00]),
            I2cTransaction::write(ADDR, vec![REG_RPDS_H, 0x01]),
            // set_autozero(): read INTERRUPT_CFG (returns 0x00), then write 0x20.
            I2cTransaction::write_read(ADDR, vec![REG_INTERRUPT_CFG], vec![0x00]),
            I2cTransaction::write(ADDR, vec![REG_INTERRUPT_CFG, 0x20]),
            // clear_autozero(): read INTERRUPT_CFG (returns 0x20), then write 0x30.
            I2cTransaction::write_read(ADDR, vec![REG_INTERRUPT_CFG], vec![0x20]),
            I2cTransaction::write(ADDR, vec![REG_INTERRUPT_CFG, 0x30]),
            // set_autorifp(): read INTERRUPT_CFG (returns 0x30), then write 0xB0.
            I2cTransaction::write_read(ADDR, vec![REG_INTERRUPT_CFG], vec![0x30]),
            I2cTransaction::write(ADDR, vec![REG_INTERRUPT_CFG, 0xB0]),
            // clear_autorifp(): read INTERRUPT_CFG (returns 0xB0), then write 0xF0.
            I2cTransaction::write_read(ADDR, vec![REG_INTERRUPT_CFG], vec![0xB0]),
            I2cTransaction::write(ADDR, vec![REG_INTERRUPT_CFG, 0xF0]),
            // configure_interrupt(drdy=true, f_fth=true, f_ovr=true, f_fss5=true,
            //                    int_s=3, active_low=true, open_drain=true):
            //   ctrl3 = (1<<7)|(1<<6)|(1<<5)|(1<<4)|(1<<3)|(1<<2)|3 = 0xFF
            I2cTransaction::write(ADDR, vec![REG_CTRL_REG3, 0xFF]),
            // configure_pressure_interrupt(high_en=true, low_en=false,
            //                             threshold_hPa=16.0, latch=true):
            //   raw_ths = 16*16 = 256 = 0x0100 -> THS_P_L=0x00, THS_P_H=0x01
            //   current INTERRUPT_CFG (returns 0xF0), new_cfg = 0xF0 | (1<<2)|(1<<1)|0 = 0xF6
            I2cTransaction::write(ADDR, vec![REG_THS_P_L, 0x00]),
            I2cTransaction::write(ADDR, vec![REG_THS_P_H, 0x01]),
            I2cTransaction::write_read(ADDR, vec![REG_INTERRUPT_CFG], vec![0xF0]),
            I2cTransaction::write(ADDR, vec![REG_INTERRUPT_CFG, 0xF6]),
            // enable_fifo(mode=1, watermark=16):
            //   fifo_ctrl = (1<<5)|16 = 0x30
            //   ctrl_reg2 (returns 0x10) -> 0x50
            I2cTransaction::write(ADDR, vec![REG_FIFO_CTRL, 0x30]),
            I2cTransaction::write_read(ADDR, vec![REG_CTRL_REG2], vec![0x10]),
            I2cTransaction::write(ADDR, vec![REG_CTRL_REG2, 0x50]),
            // disable_fifo():
            //   ctrl_reg2 (returns 0x50) -> 0x10
            //   FIFO_CTRL <- 0
            I2cTransaction::write_read(ADDR, vec![REG_CTRL_REG2], vec![0x50]),
            I2cTransaction::write(ADDR, vec![REG_CTRL_REG2, 0x10]),
            I2cTransaction::write(ADDR, vec![REG_FIFO_CTRL, 0x00]),
            // fifo_status()
            I2cTransaction::write_read(ADDR, vec![REG_FIFO_STATUS], vec![0x80]),
            // reset_lpf(): read LPFP_RES
            I2cTransaction::write_read(ADDR, vec![REG_LPFP_RES], vec![0x00]),
        ]);
        let i2c = I2cMock::new(&transactions);

        let mut chip = Lps33hwFull::new(i2c, ADDR).expect("init");

        chip.configure(2, true, true, 1, false, false).expect("configure");
        let (p, t) = chip.one_shot().expect("one_shot");
        assert!((p - 100.0).abs() < 1e-3);
        assert!((t - 25.0).abs() < 1e-3);

        let st = chip.status().expect("status");
        assert_eq!(st, 0x03);
        let intsrc = chip.interrupt_status().expect("interrupt_status");
        assert_eq!(intsrc, 0x04);

        chip.reset().expect("reset");
        chip.reboot().expect("reboot");
        chip.set_pressure_offset(16.0).expect("offset");
        chip.set_autozero().expect("autozero");
        chip.clear_autozero().expect("clear_autozero");
        chip.set_autorifp().expect("autorifp");
        chip.clear_autorifp().expect("clear_autorifp");
        chip.configure_interrupt(true, true, true, true, 3, true, true).expect("interrupt");
        chip.configure_pressure_interrupt(true, false, 16.0, true).expect("press_interrupt");
        chip.enable_fifo(1, 16).expect("enable_fifo");
        chip.disable_fifo().expect("disable_fifo");
        let fst = chip.fifo_status().expect("fifo_status");
        assert_eq!(fst, 0x80);
        chip.reset_lpf().expect("reset_lpf");

        chip.inner.i2c.done();
    }
}