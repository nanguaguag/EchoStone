package com.melonhu.echovault.ipc

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EchoBridgeProviderTest {
    @Test
    fun permitsSystemAppIdAcrossUsersAndRejectsOtherCallers() {
        assertTrue(EchoBridgeProvider.isAuthorizedSystemUid(1000))
        assertTrue(EchoBridgeProvider.isAuthorizedSystemUid(1001000))
        assertFalse(EchoBridgeProvider.isAuthorizedSystemUid(10250))
        assertFalse(EchoBridgeProvider.isAuthorizedSystemUid(0))
        assertFalse(EchoBridgeProvider.isAuthorizedSystemUid(2000))
        assertFalse(EchoBridgeProvider.isAuthorizedSystemUid(-1000))
    }

    @Test
    fun permitsOnlySystemSignedSystemUiForStealthQuery() {
        assertTrue(EchoBridgeProvider.isAuthorizedSystemUiPackages(arrayOf("com.android.systemui"), true))
        assertFalse(EchoBridgeProvider.isAuthorizedSystemUiPackages(arrayOf("com.android.systemui"), false))
        assertFalse(EchoBridgeProvider.isAuthorizedSystemUiPackages(arrayOf("com.example.fake"), true))
        assertFalse(EchoBridgeProvider.isAuthorizedSystemUiPackages(null, true))
    }
}
