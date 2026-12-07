#pragma once
// HUB75 on the Arduino-ESP32 core uses the ESP-IDF implementation. Other chips
// and Arduino cores are not supported, so this header is empty for them.
#if defined(ARDUINO_ARCH_ESP32)
#include <sdkconfig.h>
#if CONFIG_IDF_TARGET_ESP32 || CONFIG_IDF_TARGET_ESP32S3
#include "HUB75ConnectionESPIDF.h"

/** @brief HUB75 connection for Arduino sketches on ESP32 and ESP32-S3. */
using HUB75ConnectionArduino = HUB75ConnectionESPIDF;
#endif
#endif
