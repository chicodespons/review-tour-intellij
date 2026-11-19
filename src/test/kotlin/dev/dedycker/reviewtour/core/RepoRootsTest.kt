package dev.dedycker.reviewtour.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class RepoRootsTest {

    @ParameterizedTest(name = "{0} vs {1} on windows={2} -> {3}")
    @CsvSource(
        "C:/dev/shop,        C:\\dev\\shop,       true,  true",
        "C:/dev/shop/,       c:/DEV/Shop,         true,  true",
        "/c/dev/shop,        C:/dev/shop,         true,  true",
        "C:/dev/shop,        C:/dev/shop-wt,      true,  false",
        "/home/me/shop,      /home/me/shop/,      false, true",
        "/home/me/Shop,      /home/me/shop,       false, false",
        "/home/me/shop,      /home/me/shop-wt,    false, false",
    )
    fun `same root`(a: String, b: String, windows: Boolean, expected: Boolean) {
        assertEquals(expected, RepoRoots.same(a, b, windows))
    }
}
