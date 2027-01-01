package com.tvremote.androidtv

import kotlin.test.Test
import kotlin.test.assertFailsWith

class KeystoreIdentityTest {
    /** There is no Android Keystore here, so each call fails the way it does on a phone whose Keystore is broken. */
    @Test
    fun `a broken Keystore is a failure the app can report`() {
        assertFailsWith<AtvException.NoPhoneKey> { loadKeystoreIdentity(mayCreate = true) }
        assertFailsWith<AtvException.NoPhoneKey> { loadKeystoreIdentity(mayCreate = false) }
        assertFailsWith<AtvException.NoPhoneKey> { replaceKeystoreIdentity() }
    }
}
