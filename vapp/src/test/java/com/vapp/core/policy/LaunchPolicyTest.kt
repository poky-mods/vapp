package com.vapp.core.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The launch-mode/orientation mapping is the part of the stub path that must not
 * be guessed, so it is pinned here rather than discovered on a device.
 */
class LaunchPolicyTest {

    private val landscapeish = listOf(0, 6, 8, 11)
    private val portraitish = listOf(1, 7, 9, 12)

    @Test
    fun launchModeWinsOverOrientation() {
        // A singleTask portrait activity cannot land on the Portrait stub: launch
        // mode is the property the framework enforces, orientation is applied on
        // resume instead.
        assertEquals(
            StubVariant.SINGLE_TASK,
            LaunchPolicy.variantFor(LaunchPolicy.LAUNCH_SINGLE_TASK, 1),
        )
        assertEquals(
            StubVariant.SINGLE_TOP,
            LaunchPolicy.variantFor(LaunchPolicy.LAUNCH_SINGLE_TOP, 0),
        )
    }

    @Test
    fun singleInstanceFallsBackToSingleTask() {
        assertEquals(
            StubVariant.SINGLE_TASK,
            LaunchPolicy.variantFor(LaunchPolicy.LAUNCH_SINGLE_INSTANCE, LaunchPolicy.ORIENTATION_UNSPECIFIED),
        )
    }

    @Test
    fun orientationSelectsVariantWhenLaunchModeIsDefault() {
        for (code in landscapeish) {
            assertEquals("landscape $code", StubVariant.LANDSCAPE, LaunchPolicy.variantFor(0, code))
        }
        for (code in portraitish) {
            assertEquals("portrait $code", StubVariant.PORTRAIT, LaunchPolicy.variantFor(0, code))
        }
    }

    @Test
    fun unspecifiedOrientationAndMultipleLaunchModeUseTheDefaultStub() {
        assertEquals(
            StubVariant.DEFAULT,
            LaunchPolicy.variantFor(LaunchPolicy.LAUNCH_MULTIPLE, LaunchPolicy.ORIENTATION_UNSPECIFIED),
        )
        // Free-form orientations (user, sensor, locked) are not landscape or portrait.
        for (code in listOf(2, 3, 4, 5, 10, 13, 14)) {
            assertEquals("free $code", StubVariant.DEFAULT, LaunchPolicy.variantFor(0, code))
        }
    }

    @Test
    fun stubClassNameComposesSlotAndSuffix() {
        assertEquals("StubActivityP0", LaunchPolicy.stubClassName("StubActivityP", 0, StubVariant.DEFAULT))
        assertEquals("StubActivityP3", LaunchPolicy.stubClassName("StubActivityP", 3, StubVariant.SINGLE_TASK))
    }

    @Test
    fun newTaskIsDetected() {
        assertTrue(LaunchPolicy.wantsNewTask(LaunchPolicy.FLAG_ACTIVITY_NEW_TASK))
        assertTrue(LaunchPolicy.wantsNewTask(LaunchPolicy.FLAG_ACTIVITY_NEW_DOCUMENT))
        assertFalse(LaunchPolicy.wantsNewTask(0))
    }

    @Test
    fun singleInstanceLaunchModesExpectOnNewIntent() {
        assertTrue(LaunchPolicy.prefersSingleInstance(LaunchPolicy.LAUNCH_SINGLE_TOP))
        assertTrue(LaunchPolicy.prefersSingleInstance(LaunchPolicy.LAUNCH_SINGLE_TASK))
        assertFalse(LaunchPolicy.prefersSingleInstance(LaunchPolicy.LAUNCH_MULTIPLE))
    }
}
