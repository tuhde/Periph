#include <Wire.h>
#include <Periph.h>
#include <math.h>

I2CConnection conn(Wire, 0x20);
FXAS21002CFull gyro(conn);

static float fifo[32 * 3];

void setup() {
  Serial.begin(115200);
  Wire.begin();

  gyro.configure(200.0f, 500, 0, false);                       // Configure ADC, (odrHz, fullScaleDps, bandwidth 0-2, doubleRange) -> bool
  // sets ODR=200 Hz, full scale=±500 dps, LPF widest, FS_DOUBLE off

  gyro.setHighPass(true, 1);                                   // Set high-pass filter, (enable, cutoff 0-3) -> bool
  // enables the HPF with cutoff code 1

  gyro.setFifo(FXAS21002CFull::FIFO_CIRCULAR, 16);             // Configure FIFO, (mode FIFO_OFF/FIFO_CIRCULAR/FIFO_STOP, watermark 0-32) -> bool
  // circular buffer with a watermark flag at 16 samples

  gyro.setRateThreshold(100.0f, 7, 5, true, false);            // Set rate threshold, (thresholdDps, axes mask, count, latch, clearOnBelow) -> void
  // flags |rate| above 100 dps on any axis for 5 samples, latched

  gyro.setInterruptPin(false, false);                          // Set INT pin electrical mode, (activeHigh, openDrain) -> void
  // INT pins active-low push-pull

  gyro.enableInterrupt(FXAS21002CFull::SOURCE_RATE_THRESHOLD, 1); // Enable interrupt source, (source, pin 1/2) -> bool
  // routes the rate-threshold event to INT1

  gyro.setWrapToOne(false);                                    // Set auto-increment wrap, (enable) -> void
  // register pointer wraps to STATUS after OUT_Z_LSB

  Serial.print("WHO_AM_I: 0x"); Serial.println(gyro.whoAmI(), HEX);  // Read WHO_AM_I, () -> uint8_t
  // returns 0xD7

  Serial.print("temperature: "); Serial.print((int)gyro.temperature()); Serial.println(" degC");  // Read temperature, () -> int8_t degC
  Serial.print("status: 0x"); Serial.println(gyro.readStatus(), HEX);  // Read DR_STATUS, () -> uint8_t
}

void loop() {
  if (gyro.dataReady()) {                                      // Check data ready, () -> bool
    float x, y, z;
    gyro.gyro(x, y, z);                                        // Read angular rate, () -> rad/s
    float dx, dy, dz;
    gyro.gyroDps(dx, dy, dz);                                  // Read angular rate, () -> deg/s
    int16_t rx, ry, rz;
    gyro.gyroRaw(rx, ry, rz);                                  // Read raw counts, () -> int16_t x3
    Serial.print("rad/s=("); Serial.print(x, 3); Serial.print(","); Serial.print(y, 3); Serial.print(","); Serial.print(z, 3);
    Serial.print(") dps=("); Serial.print(dx, 1); Serial.print(","); Serial.print(dy, 1); Serial.print(","); Serial.print(dz, 1);
    Serial.print(") raw=("); Serial.print(rx); Serial.print(","); Serial.print(ry); Serial.print(","); Serial.print(rz); Serial.println(")");
    if (gyro.fifoCount() >= 16) {                              // Read FIFO sample count, () -> uint8_t
      size_t n = gyro.readFifo(fifo, 32);                      // Drain the FIFO, (buffer, maxSamples) -> size_t, rad/s
      Serial.print("FIFO: "); Serial.print((unsigned)n); Serial.println(" samples");
    }
    uint8_t flags = gyro.pollInterrupt();                      // Read interrupt sources, () -> uint8_t
    if (flags & FXAS21002CFull::SOURCE_RATE_THRESHOLD) {
      Serial.print("rate threshold: 0x"); Serial.println(gyro.readRateThreshold(), HEX);  // Read RT_SRC (clears latch), () -> uint8_t
    }
  }
  delay(10);
}
