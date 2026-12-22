package com.ekincare.sec

import org.junit.Assert.assertEquals
import org.junit.Test

class KeyProofTest {
    @Test fun bindsFreshProofToInstallationDigest() {
        assertEquals("PVVVqj2TZhFeHmtu6I0Idrk-4c6z6Is2QphcUFDyBw4", KeyProof.requestHash("fresh", "a".repeat(64)))
    }

    @Test fun bindsPlayRequestToNonceAndLeafUsingServerEncoding() {
        assertEquals("GHGskIEhK9lR0T7miAJMi86oGeTEhjmQ8DGBZpAYGro", KeyProof.requestHash("challenge", "bGVhZg==.cm9vdA=="))
    }
}
