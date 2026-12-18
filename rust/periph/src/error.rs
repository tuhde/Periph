//! Error type shared by drivers that can fail for reasons other than a bus error.

/// A bus error, or a condition reported by the chip that prevents the driver
/// from continuing.
///
/// `E` is the error type of the underlying `embedded-hal` bus. Bus errors
/// convert with `?` through the [`From`] implementation.
#[derive(Debug)]
pub enum ChipError<E> {
    /// The underlying bus returned an error.
    Bus(E),
    /// An identification register did not hold the expected value: wrong chip,
    /// wrong address, no chip at all, or a wiring problem.
    BadChipId {
        /// Value the driver expected (the primary one, if several are accepted).
        expected: u32,
        /// Value read from the chip.
        found: u32,
    },
    /// The chip answered but did not finish in time.
    Timeout,
    /// The chip flags its output as not valid; holds the chip's validity code.
    DataNotValid(u8),
    /// The factory calibration data read from the chip is invalid.
    InvalidCalibration,
    /// No magnet is detected by a magnetic sensor.
    MagnetNotDetected,
    /// A configuration register did not read back as written.
    VerifyFailed {
        /// Value that was written.
        expected: u32,
        /// Value read back.
        found: u32,
    },
}

impl<E> From<E> for ChipError<E> {
    fn from(e: E) -> Self {
        ChipError::Bus(e)
    }
}
