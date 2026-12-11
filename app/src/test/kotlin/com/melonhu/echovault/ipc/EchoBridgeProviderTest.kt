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
}
