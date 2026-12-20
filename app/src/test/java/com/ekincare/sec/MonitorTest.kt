package com.ekincare.sec

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MonitorTest {
    @Test fun noPassAfterStartupDeadlineIsRejected() {
        assertTrue(EnvGuard.recentPass(14999, 10000, 0))
        assertFalse(EnvGuard.recentPass(15000, 10000, 0))
    }

    @Test fun rejectsStoppedMonitorAndAcceptsCurrentScan() {
        assertTrue(EnvGuard.recentPass(20000, 10000, 19000))
        assertFalse(EnvGuard.recentPass(20000, 10000, 15000))
    }

    @Test fun toleratesSchedulingDelayOnResume() {
        assertTrue(EnvGuard.recentPass(100001, 100000, 1000))
        assertFalse(EnvGuard.recentPass(105000, 100000, 1000))
    }

    @Test fun rejectsInvalidTimestamps() {
        assertFalse(EnvGuard.recentPass(20000, 10000, 20001))
        assertFalse(EnvGuard.recentPass(20000, 10000, -1))
    }
}
