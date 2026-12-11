package com.sammyi57.pdftools

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatesTest {
  @Test fun comparesVersions() {
    assertTrue(isNewer("v2.2.0", "2.1.0"))
    assertTrue(isNewer("v2.10.0", "2.9.3"))
    assertTrue(isNewer("3", "2.9.9"))
    assertFalse(isNewer("v2.1.0", "2.1.0"))
    assertFalse(isNewer("v2.1", "2.1.0"))
    assertFalse(isNewer("v2.0.9", "2.1.0"))
    assertFalse(isNewer("", "2.1.0"))
  }
}
