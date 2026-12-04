pub mod ak8975;
pub mod as5600;
pub mod hmc5883l;
pub mod ist8310;
pub use ak8975::{Ak8975Minimal, Ak8975Full};
pub use as5600::{As5600Minimal, As5600Full};
pub use hmc5883l::{Hmc5883lMinimal, Hmc5883lFull};
pub use ist8310::{Ist8310Minimal, Ist8310Full};
