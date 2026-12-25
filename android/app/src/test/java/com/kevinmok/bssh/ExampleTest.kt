package com.kevinmok.bssh

import org.junit.Assert.assertEquals
import org.junit.Test

class ExampleTest {
    @Test
    fun backgroundIsGitHubDarkCanvas() {
        assertEquals(0x0d, (BACKGROUND_COLOR shr 16) and 0xff)
        assertEquals(0x11, (BACKGROUND_COLOR shr 8) and 0xff)
        assertEquals(0x17, BACKGROUND_COLOR and 0xff)
    }
}
