#include <Wire.h>
#include <Periph.h>
#include <math.h>

I2CConnection conn(Wire, 0x20);
FXAS21002CFull gyro(conn);

static float fifo[32 * 3];
static float offZ = 0.0f;
static float yaw = 0.0f;
static uint32_t last, nextPrint, endMs;

static void waitData() {
  while (!gyro.dataReady()) delay(1);                          // Check data ready, () -> bool
}

void setup() {
  Serial.begin(115200);
  Wire.begin();

  // --- Configure for a yaw integrator at 200 Hz, ±500 dps ---
  // 200 Hz gives a 5 ms integration step; ±500 dps leaves headroom for brisk
  // hand rotation; LPF code 0 keeps the widest bandwidth.
  gyro.configure(200.0f, 500, 0, false);                       // Configure ADC, (odrHz, fullScaleDps, bandwidth 0-2, doubleRange) -> bool

  // --- Calibrate the zero-rate offset (keep the device still) ---
  // Averaging 200 samples (1 s) gives the per-axis bias to subtract later.
  Serial.println("Calibrating, keep the device stationary...");
  float sumX = 0, sumY = 0, sumZ = 0;
  for (int i = 0; i < 200; i++) {
    waitData();
    float x, y, z;
    gyro.gyro(x, y, z);                                        // Read angular rate, () -> rad/s
    sumX += x; sumY += y; sumZ += z;
  }
  offZ = sumZ / 200;
  Serial.print("offsets: x="); Serial.print(sumX / 200, 5);
  Serial.print(" y="); Serial.print(sumY / 200, 5);
  Serial.print(" z="); Serial.print(offZ, 5); Serial.println(" rad/s");

  last = millis();
  nextPrint = last + 1000;
  endMs = last + 10000;
}

void loop() {
  // --- Integrate yaw for 10 s, flag shakes ---
  // Accumulate the offset-corrected z rate over the measured step time and print
  // the angle once per second. A vector magnitude above 3 rad/s prints SHAKE.
  static bool integrating = true;
  if (integrating) {
    if ((int32_t)(endMs - last) <= 0) { integrating = false; return; }
    if (gyro.dataReady()) {
      float x, y, z;
      gyro.gyro(x, y, z);
      uint32_t now = millis();
      yaw += (z - offZ) * (float)(now - last) * 1e-3f;
      last = now;
      if (sqrtf(x * x + y * y + z * z) > 3.0f) Serial.println("SHAKE");
      if ((int32_t)(now - nextPrint) >= 0) {
        Serial.print("yaw = "); Serial.print(yaw, 3); Serial.println(" rad");
        nextPrint += 1000;
      }
    } else {
      delay(1);
    }
    return;
  }

  // --- Rate-threshold events ---
  // Trigger at 100 dps on all axes with a 5-sample debounce and report the events
  // through pollInterrupt for 5 s.
  gyro.setRateThreshold(100.0f, 7, 5, true, false);            // Set rate threshold, (thresholdDps, axes mask, count, latch, clearOnBelow) -> void
  gyro.enableInterrupt(FXAS21002CFull::SOURCE_RATE_THRESHOLD, 1); // Enable interrupt source, (source, pin 1/2) -> bool
  uint32_t until = millis() + 5000;
  while ((int32_t)(until - millis()) > 0) {
    if (gyro.pollInterrupt() & FXAS21002CFull::SOURCE_RATE_THRESHOLD) {  // Read interrupt sources, () -> uint8_t
      Serial.print("rate threshold event: RT_SRC=0x"); Serial.println(gyro.readRateThreshold(), HEX);  // Read RT_SRC (clears latch), () -> uint8_t
    }
    delay(50);
  }
  gyro.disableInterrupt(FXAS21002CFull::SOURCE_RATE_THRESHOLD);  // Disable interrupt source, (source) -> bool

  // --- Temperature and self-test ---
  // The temperature sensor is 1 degC/LSB; the self-test needs a stationary device.
  Serial.print("temperature: "); Serial.print((int)gyro.temperature()); Serial.println(" degC");  // Read temperature, () -> int8_t degC
  int16_t sx, sy, sz;
  gyro.selfTest(sx, sy, sz);                                   // Run self-test, () -> count deltas
  Serial.print("self-test deltas: x="); Serial.print(sx);
  Serial.print(" y="); Serial.print(sy);
  Serial.print(" z="); Serial.println(sz);

  // --- Drain the FIFO in circular mode ---
  // Let the FIFO fill for 100 ms, then read everything it holds.
  gyro.setFifo(FXAS21002CFull::FIFO_CIRCULAR, 0);              // Configure FIFO, (mode, watermark 0-32) -> bool
  delay(100);
  Serial.print("FIFO holds "); Serial.print((unsigned)gyro.fifoCount()); Serial.println(" samples");  // Read FIFO sample count, () -> uint8_t
  Serial.print("drained "); Serial.print((unsigned)gyro.readFifo(fifo, 32)); Serial.println(" samples");  // Drain the FIFO, (buffer, maxSamples) -> size_t, rad/s
  gyro.setFifo(FXAS21002CFull::FIFO_OFF, 0);

  while (true) delay(1000);
}
