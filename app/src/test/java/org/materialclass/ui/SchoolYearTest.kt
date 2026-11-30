package org.materialclass.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SchoolYearTest {
	@Test
	fun formatsTheFullSchoolYear() {
		assertEquals("2026-2027", formatSchoolYear(2026))
	}

	@Test
	fun omitsAMissingSchoolYear() {
		assertNull(formatSchoolYear(null))
	}

	@Test
	fun formatsIntegerBoundariesWithoutOverflow() {
		assertEquals("2147483647-2147483648", formatSchoolYear(Int.MAX_VALUE))
		assertEquals("-2147483648--2147483647", formatSchoolYear(Int.MIN_VALUE))
	}
}
