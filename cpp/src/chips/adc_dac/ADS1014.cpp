#include "ADS1014.h"

int16_t ADS1014Minimal::readRaw() {
    return _convert(0);
}

float ADS1014Minimal::readVoltage() {
    return readRaw() * _lsb();
}
