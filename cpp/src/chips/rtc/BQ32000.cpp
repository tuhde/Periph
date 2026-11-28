#include "BQ32000.h"

// ppm per CAL step: S = 0 slows the RTC (+), S = 1 speeds it up (−).
static constexpr float PPM_PER_STEP_SLOW = 1e6f / 491520.0f;
static constexpr float PPM_PER_STEP_FAST = 1e6f / 245760.0f;

// BQ32000Minimal

BQ32000Minimal::BQ32000Minimal(RegisterConnection& connection) : _connection(connection) {
    uint8_t buf[7];
    _connection.read(REG_SECONDS, buf, 7);  // presence check (no identity register)
}

void BQ32000Minimal::_writeReg(uint8_t reg, uint8_t value) {
    _connection.write(reg, &value, 1);
}

uint8_t BQ32000Minimal::_readReg(uint8_t reg) {
    uint8_t buf[1];
    _connection.read(reg, buf, 1);
    return buf[0];
}

void BQ32000Minimal::_update(uint8_t reg, uint8_t clearMask, uint8_t setBits) {
    uint8_t value = _readReg(reg);
    _writeReg(reg, (uint8_t)((value & (uint8_t)~clearMask) | setBits));
}

uint8_t BQ32000Minimal::_bcdToInt(uint8_t bcd) { return (uint8_t)(((bcd >> 4) & 0x0F) * 10 + (bcd & 0x0F)); }

uint8_t BQ32000Minimal::_intToBcd(uint8_t value) { return (uint8_t)(((value / 10) << 4) | (value % 10)); }

void BQ32000Minimal::getDatetime(DateTime& dt) {
    uint8_t buf[7];
    _connection.read(REG_SECONDS, buf, 7);
    dt.second  = _bcdToInt((uint8_t)(buf[0] & 0x7F));
    dt.minute  = _bcdToInt((uint8_t)(buf[1] & 0x7F));
    dt.hour    = _bcdToInt((uint8_t)(buf[2] & 0x3F));
    dt.weekday = (uint8_t)(((buf[3] & 0x07) + 6) % 7);
    dt.day     = _bcdToInt((uint8_t)(buf[4] & 0x3F));
    dt.month   = _bcdToInt((uint8_t)(buf[5] & 0x1F));
    dt.year    = (uint16_t)(2000 + _bcdToInt(buf[6]));
}

bool BQ32000Minimal::setDatetime(const DateTime& dt) {
    if (dt.year < 2000 || dt.year > 2099 || dt.weekday > 6) return false;
    uint8_t buf[7];
    buf[0] = (uint8_t)(_intToBcd(dt.second) & 0x7F);  // STOP = 0
    buf[1] = (uint8_t)(_intToBcd(dt.minute) & 0x7F);  // OF = 0
    buf[2] = (uint8_t)(_intToBcd(dt.hour) & 0x3F);    // CENT_EN = CENT = 0
    buf[3] = (uint8_t)(dt.weekday + 1);
    buf[4] = (uint8_t)(_intToBcd(dt.day) & 0x3F);
    buf[5] = (uint8_t)(_intToBcd(dt.month) & 0x1F);
    buf[6] = _intToBcd((uint8_t)(dt.year - 2000));
    _connection.write(REG_SECONDS, buf, 7);
    return true;
}

// BQ32000Full

bool BQ32000Full::oscillatorFailed() { return (_readReg(REG_MINUTES) & MINUTES_OF) != 0; }

void BQ32000Full::clearOscillatorFail() { _update(REG_MINUTES, MINUTES_OF, 0); }

void BQ32000Full::stopOscillator() { _update(REG_SECONDS, 0, SECONDS_STOP); }

void BQ32000Full::startOscillator() { _update(REG_SECONDS, SECONDS_STOP, 0); }

void BQ32000Full::setCentury(bool enable, uint8_t century) {
    uint8_t bits = (uint8_t)((enable ? HOURS_CENT_EN : 0) | (century ? HOURS_CENT : 0));
    _update(REG_CENT_HOURS, HOURS_CENT_EN | HOURS_CENT, bits);
}

void BQ32000Full::getCentury(bool& enabled, uint8_t& century) {
    uint8_t reg = _readReg(REG_CENT_HOURS);
    enabled = (reg & HOURS_CENT_EN) != 0;
    century = (reg & HOURS_CENT) ? 1 : 0;
}

float BQ32000Full::calibrationToPpm(uint8_t calCfg1) {
    uint8_t cal = calCfg1 & CFG1_CAL;
    if (calCfg1 & CFG1_S) return -(float)cal * PPM_PER_STEP_FAST;
    return (float)cal * PPM_PER_STEP_SLOW;
}

uint8_t BQ32000Full::ppmToCalibration(float ppm) {
    if (ppm >= 0.0f) {
        int cal = (int)(ppm / PPM_PER_STEP_SLOW + 0.5f);
        return (uint8_t)(cal > 31 ? 31 : cal);
    }
    int cal = (int)(-ppm / PPM_PER_STEP_FAST + 0.5f);
    if (cal > 31) cal = 31;
    return cal ? (uint8_t)(CFG1_S | cal) : 0;
}

bool BQ32000Full::setCalibration(float ppm) {
    if (!(ppm >= CALIBRATION_MIN_PPM && ppm <= CALIBRATION_MAX_PPM)) return false;
    _update(REG_CAL_CFG1, CFG1_S | CFG1_CAL, ppmToCalibration(ppm));
    return true;
}

float BQ32000Full::getCalibration() { return calibrationToPpm(_readReg(REG_CAL_CFG1)); }

void BQ32000Full::setIrq(bool level) { _update(REG_CAL_CFG1, CFG1_FT | CFG1_OUT, level ? CFG1_OUT : 0); }

void BQ32000Full::_writeSfr(uint8_t value) {
    _writeReg(REG_SF_KEY1, 0x5E);
    _writeReg(REG_SF_KEY2, 0xC7);
    _writeReg(REG_SFR, value);
}

bool BQ32000Full::setCalibrationOutput(uint16_t hz) {
    if (hz == 0) {
        _update(REG_CAL_CFG1, CFG1_FT, 0);
        return true;
    }
    if (hz != 512 && hz != 1) return false;
    _writeSfr(hz == 1 ? SFR_FTF : 0);
    _update(REG_CAL_CFG1, 0, CFG1_FT);
    return true;
}

void BQ32000Full::enableTrickleCharge(bool fetBypass) {
    _update(REG_CFG2, CFG2_MASK, (uint8_t)(TCHE_ACTIVE | (fetBypass ? CFG2_TCFE : 0)));
    _update(REG_TCH2, 0, TCH2_SWITCH);
}

void BQ32000Full::disableTrickleCharge() {
    _update(REG_CFG2, CFG2_MASK, TCHE_INACTIVE);
    _update(REG_TCH2, TCH2_SWITCH, 0);
}

int BQ32000Full::readRegister(uint8_t reg) {
    if (reg > REG_CFG2) return -1;
    return _readReg(reg);
}

bool BQ32000Full::writeRegister(uint8_t reg, uint8_t value) {
    if (reg > REG_CFG2) return false;
    if (reg == REG_TCH2)
        _update(reg, TCH2_SWITCH, (uint8_t)(value & TCH2_SWITCH));
    else if (reg == REG_CFG2)
        _update(reg, CFG2_MASK, (uint8_t)(value & CFG2_MASK));
    else
        _writeReg(reg, value);
    return true;
}
