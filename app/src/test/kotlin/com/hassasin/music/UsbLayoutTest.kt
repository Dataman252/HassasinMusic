package com.hassasin.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/** A UAC2 DAC like the iBasso DC04 Ultra: a PCM alt and a native-DSD (RAW_DATA) alt, both with 32-bit slots. */
class UsbLayoutTest {
    private fun b(vararg v: Int) = v.map { it.toByte() }
    private fun u32(x: Long) = intArrayOf((x and 0xFF).toInt(), ((x shr 8) and 0xFF).toInt(), ((x shr 16) and 0xFF).toInt(), ((x shr 24) and 0xFF).toInt())

    private fun alt(alt: Int, formats: Long, slot: Int, bits: Int): List<Byte> =
        b(9, 0x04, 1, alt, 1, 1, 2, 0x20, 0) +                                   // AS interface 1, this alt
        b(16, 0x24, 0x01, 2, 0, 1, *u32(formats), 2, 0, 0, 0, 0, 0) +             // AS_GENERAL: link 2, Type I, bmFormats, 2 ch
        b(6, 0x24, 0x02, 1, slot, bits) +                                         // FORMAT_TYPE I
        b(7, 0x05, 0x01, 0x05, 0x00, 0x04, 1)                                     // iso OUT, async, 1024 bytes

    private fun dac(vararg alts: List<Byte>): ByteArray = (
        b(9, 0x04, 0, 0, 0, 1, 1, 0x20, 0) +                                      // AudioControl, UAC2
        b(17, 0x24, 0x02, 2, 0x01, 0x01, 0, 9, 2, 0, 0, 0, 0, 0, 0, 0, 0) +       // USB streaming input terminal 2, clock 9
        b(9, 0x04, 1, 0, 0, 1, 2, 0x20, 0) +                                      // AS interface 1, alt 0
        alts.flatMap { it }
    ).toByteArray()

    @Test fun nativeDsdAltIsNeverUsedForPcm() {
        val layout = DacLayout.parse(dac(alt(1, 0x1, 2, 16), alt(2, 0x1, 4, 32), alt(3, 0x80000000L, 4, 32)))
        assertNotNull(layout)
        assertEquals(listOf(1, 2), layout!!.alts.map { it.alt })
        assertEquals(2, layout.alts.last().alt) // the 32-bit pick is the PCM alt
    }

    @Test fun plainPcmDacUnchanged() {
        val layout = DacLayout.parse(dac(alt(1, 0x1, 3, 24), alt(2, 0x1, 4, 32)))
        assertEquals(listOf(1, 2), layout!!.alts.map { it.alt })
    }
}
