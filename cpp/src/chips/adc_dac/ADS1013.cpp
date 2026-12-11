#include "ADS1013.h"

int16_t ADS1013Minimal::readRaw() {
    return _convert(0);
}

float ADS1013Minimal::readVoltage() {
    return readRaw() * 0.001f;
}
