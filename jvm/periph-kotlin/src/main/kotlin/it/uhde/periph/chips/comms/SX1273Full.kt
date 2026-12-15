package it.uhde.periph.chips.comms

import it.uhde.periph.connection.Connection
import it.uhde.periph.connection.OutputPin

/**
 * SX1273 LoRa transceiver — full driver (Kotlin). Identical to [SX1272Full] but limited to
 * spreading factors 6–9.
 *
 * @param transport configured SPI connection; its `intPin()` (DIO0) is optional
 * @param frequencyHz carrier frequency in Hz (860 MHz to 1020 MHz)
 * @param paBoost true for the PA_BOOST pin, false for RFO
 * @param resetPin optional RESET output (active high; null if not wired)
 */
class SX1273Full(transport: Connection, frequencyHz: Long, paBoost: Boolean, resetPin: OutputPin? = null) :
    SX1272Full(transport, frequencyHz, paBoost, 9, resetPin)
