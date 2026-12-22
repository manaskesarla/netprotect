package com.netprotect.app

import org.junit.Assert.assertTrue
import org.junit.Test

class HouseUrlTest {
    /** WebViewAssetLoader only serves this reserved HTTPS host. */
    @Test
    fun houseIsLoadedFromPackagedFiles() {
        assertTrue(HOUSE_URL.startsWith("https://appassets.androidplatform.net/assets/"))
    }
}
