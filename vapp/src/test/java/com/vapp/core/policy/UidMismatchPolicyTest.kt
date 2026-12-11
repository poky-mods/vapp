package com.vapp.core.policy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UidMismatchPolicyTest {

    @Test
    fun jobschedulerUidRejectionIsRecoverable() {
        // The exact shape an Android 14+ device throws for a cloned app: the job
        // is scheduled with the host uid but names the guest package.
        assertTrue(
            UidMismatchPolicy.isRecoverable(
                "java.lang.IllegalArgumentException",
                "uid 10234 cannot schedule job in com.example.guest",
            ),
        )
    }

    @Test
    fun remoteSecurityComplaintsAreRecoverable() {
        assertTrue(
            UidMismatchPolicy.isRecoverable(
                "android.os.RemoteException",
                "android.os.SecurityException: verifyCallingPackage: com.example.guest",
            ),
        )
        assertTrue(
            UidMismatchPolicy.isRecoverable(
                "java.lang.SecurityException",
                "Permission Denial: package com.example.guest is not owned by uid 10234",
            ),
        )
    }

    @Test
    fun unknownExceptionTypesAreNeverSwallowed() {
        // A guest NullPointerException must reach the crash reporter.
        assertFalse(
            UidMismatchPolicy.isRecoverable(
                "java.lang.NullPointerException",
                "uid 10234 cannot schedule job",
            ),
        )
        assertFalse(
            UidMismatchPolicy.isRecoverable(
                "kotlin.KotlinNullPointerException",
                "does not belong to",
            ),
        )
    }

    @Test
    fun aMatchingTypeWithoutAMatchingMessageIsNotRecoverable() {
        assertFalse(UidMismatchPolicy.isRecoverable("java.lang.SecurityException", null))
        assertFalse(UidMismatchPolicy.isRecoverable("java.lang.SecurityException", ""))
        assertFalse(
            UidMismatchPolicy.isRecoverable(
                "java.lang.SecurityException",
                "sensor access denied",
            ),
        )
    }

    @Test
    fun throwableOverloadUsesTheRuntimeTypeName() {
        assertTrue(
            UidMismatchPolicy.isRecoverable(
                SecurityException("Permission Denial: not owned by uid 10001"),
            ),
        )
        assertFalse(UidMismatchPolicy.isRecoverable(IllegalStateException("boom")))
    }

    @Test
    fun servicesThatRejectGuestWorkAreListed() {
        assertTrue("jobscheduler" in UidMismatchPolicy.LOCAL_ONLY_SERVICES)
        assertFalse("activity" in UidMismatchPolicy.LOCAL_ONLY_SERVICES)
    }
}
