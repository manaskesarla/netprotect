package com.netprotect.app

import com.netprotect.app.house.HOUSE_URL
import org.junit.Assert.assertTrue
import org.junit.Test

class HouseUrlTest {
    /** WebViewAssetLoader only serves this reserved HTTPS host. */
    @Test
    fun houseIsLoadedFromPackagedFiles() {
        assertTrue(HOUSE_URL.startsWith("https://appassets.androidplatform.net/assets/"))
    }
}
