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

    @Test
    fun normalizesMultiUserAppIdForVoipCallers() {
        val enabled = setOf("com.tencent.mm")
        val callerPkgs = setOf("com.tencent.mm")
        // Secondary user system UID (user 1, appId 1000) must be rejected even though uid >= 10000.
        assertFalse(
            EchoBridgeProvider.allowsVoipCaller(
                "acquire_voip_sink",
                101000,
                callerPkgs,
                enabled,
                "com.tencent.mm"
            )
        )
        // Secondary user application UID (user 1, appId 10250) with matching package is allowed.
        assertTrue(
            EchoBridgeProvider.allowsVoipCaller(
                "acquire_voip_sink",
                110250,
                callerPkgs,
                enabled,
                "com.tencent.mm"
            )
        )
    }
}
