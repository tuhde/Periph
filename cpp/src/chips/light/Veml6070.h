#pragma once
#include <stdint.h>
#include "../../connection/Connection.h"
#include "../../connection/InputPin.h"

/** @brief VEML6070 UVA light sensor (Vishay) — minimal interface.
 *
 * The chip has no register pointer: one 8-bit command byte is written to address 0x38, and the
 * 16-bit UV value is read as two single bytes, the MSB from address 0x39 and the LSB from address
 * 0x38. The driver therefore takes two plain Connections on the same bus.
 *
 * init() writes the command 0x06 (integration time 1T, running, ACK output off). readUva() does
 * not block: the caller waits at least the refresh time (125 ms at 1T with RSET = 300 kΩ) between
 * samples. The constructor does no bus access.
 *
 * @param connection Connection (I²C) at address 0x38 (command write and LSB read).
 * @param connectionMsb Connection (I²C) at address 0x39 (MSB read only; never written).
 */
class VEML6070Minimal {
public:
    static constexpr uint8_t ADDRESS     = 0x38;  ///< command write and LSB read
    static constexpr uint8_t ADDRESS_MSB = 0x39;  ///< MSB read
    static constexpr uint8_t ADDRESS_ARA = 0x18;  ///< SMBus Alert Response Address

    VEML6070Minimal(Connection& connection, Connection& connectionMsb);

    /** @brief Write the default command 0x06 (1T, running, ACK off) to address 0x38.
     *  @return false if the write was not acknowledged.
     */
    bool init();

    /** @brief Read the 16-bit UVA value (MSB from 0x39, then LSB from 0x38).
     *  @param[out] steps UV value in steps, 0-65535.
     *  @return true on success; false if a bus transfer failed.
     */
    bool readUva(uint16_t& steps);

protected:
    static constexpr uint8_t CMD_DEFAULT  = 0x06;
    static constexpr uint8_t CMD_RESERVED = 0x02;
    static constexpr uint8_t BIT_SD       = 0x01;
    static constexpr uint8_t BIT_ACK_THD  = 0x10;
    static constexpr uint8_t BIT_ACK      = 0x20;
    static constexpr uint8_t IT_SHIFT     = 2;
    static constexpr uint8_t IT_MASK      = 0x0C;

    Connection& _connection;
    Connection& _connectionMsb;
    uint8_t _command = CMD_DEFAULT;

    bool _writeCommand(uint8_t cmd);
};

/** @brief VEML6070 full interface — integration time, shutdown, ACK output, irradiance.
 *
 * Extends VEML6070Minimal with the integration time (½T, 1T, 2T, 4T), the software shutdown, the
 * ACK (alert) output with its 102/145-step threshold, the irradiance and refresh-time conversions
 * for a given RSET, and the interrupt API built on the I²C Alert Response Address (0x18). The
 * command register cannot be read back; the driver keeps a shadow copy (command()).
 *
 * @param connection Connection (I²C) at address 0x38.
 * @param connectionMsb Connection (I²C) at address 0x39.
 * @param araConnection Optional Connection (I²C) at the Alert Response Address 0x18, required by
 *        pollInterrupt(); nullptr if the host cannot address 0x18 (then watch the ACK pin as a GPIO).
 */
class VEML6070Full : public VEML6070Minimal {
public:
    VEML6070Full(Connection& connection, Connection& connectionMsb, Connection* araConnection = nullptr);

    /** @brief Clear a pending ACK (one ARA read, if an ARA connection was given), then write 0x06.
     *  @return false if the command write was not acknowledged.
     */
    bool init();

    /** @brief Refresh (integration) time for the current IT and an RSET value.
     *  @param rsetKohm RSET resistor in kΩ (300 by default).
     *  @return Seconds (1T = RSET / 2.4 ms: 300 kΩ -> 0.125 s); 0 if rsetKohm is not positive.
     */
    float refreshTime(float rsetKohm = 300.0f) const;

    /** @brief Read the UVA value and convert it to irradiance.
     *
     *  5 µW/cm² per step (0.05 W/m²) at RSET = 240 kΩ, 1T (refresh 100 ms), scaled inversely with
     *  the refresh time (inferred from the datasheet; needs confirmation on hardware).
     *  @param[out] irradiance UVA irradiance in W/m².
     *  @param rsetKohm RSET resistor in kΩ (300 by default).
     *  @return false on a bus error or a non-positive rsetKohm.
     */
    bool readIrradiance(float& irradiance, float rsetKohm = 300.0f);

    /** @brief Set the integration time (IT bits).
     *  @param factor 0.5, 1, 2 or 4.
     *  @return false (and writes nothing) for any other factor, or on a bus error.
     */
    bool setIntegrationTime(float factor);

    /** @brief The integration time factor from the shadow command: 0.5, 1, 2 or 4. */
    float getIntegrationTime() const;

    /** @brief Enter the 1 µA shutdown mode (SD = 1). @return false on a bus error. */
    bool shutdown();

    /** @brief Leave shutdown (SD = 0); wait one refresh time before reading. @return false on a bus error. */
    bool wake();

    /** @brief Configure the ACK (alert) output.
     *  @param enabled true to enable ACK activity.
     *  @param thresholdSteps 102 or 145 (ACK_THD).
     *  @return false (and writes nothing) for another threshold, or on a bus error.
     */
    bool setAck(bool enabled, uint16_t thresholdSteps = 102);

    /** @brief The last written command byte (the chip has no read-back; 0x06 after init()). */
    uint8_t command() const;

    /** @brief Subscribe to ACK assertions (falling edge on the ACK line).
     *
     *  On an edge the ARA is read (when an ARA connection exists) to release the line, and the
     *  callback receives 1 if the sensor answered.
     *  @param callback Called with 1 when the sensor asserted ACK.
     *  @param intPin Optional InputPin wired to ACK, overriding connection.intPin().
     *  @return false if no INT pin is available (nothing is subscribed).
     */
    bool onInterrupt(void (*callback)(uint8_t status), InputPin* intPin = nullptr);

    /** @brief Unsubscribe and stop delivery. */
    void offInterrupt();

    /** @brief Read the Alert Response Address once; this releases ACK.
     *  @return 1 if a device acknowledged the ARA read (the VEML6070 was alerting), 0 otherwise,
     *          -1 if no ARA connection was given (unsupported).
     */
    int pollInterrupt();

    /** @brief Enable the ACK output with a threshold (setAck(true, thresholdSteps)).
     *  @param thresholdSteps 102 or 145.
     *  @return false for another threshold, or on a bus error.
     */
    bool enableInterrupt(uint16_t thresholdSteps = 102);

    /** @brief Disable the ACK output (ACK = 0; the threshold bit is kept). @return false on a bus error. */
    bool disableInterrupt();

protected:
    Connection* _ara;
    void (*_callback)(uint8_t status) = nullptr;
    InputPin* _intPinUsed = nullptr;

    static VEML6070Full* _activeInstance;
    static void _edgeTrampoline();
    void _handleEdge();
};
