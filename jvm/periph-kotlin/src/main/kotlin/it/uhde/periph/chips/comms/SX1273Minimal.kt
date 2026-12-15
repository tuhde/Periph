package it.uhde.periph.chips.comms

import it.uhde.periph.connection.Connection

/**
 * SX1273 LoRa transceiver — minimal driver (Kotlin). Identical to [SX1272Minimal] but limited to
 * spreading factors 6–9.
 *
 * @param transport configured SPI connection
 * @param frequencyHz carrier frequency in Hz (860 MHz to 1020 MHz)
 * @param paBoost true for the PA_BOOST pin, false for RFO
 */
class SX1273Minimal(transport: Connection, frequencyHz: Long, paBoost: Boolean) :
    SX1272Minimal(transport, frequencyHz, paBoost, 9, null)
