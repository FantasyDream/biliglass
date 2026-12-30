package dev.biliglass.feature.message

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationPermissionPolicyTest {
    @Test
    fun androidBefore13NeverRequiresRuntimePermission() {
        assertFalse(NotificationPermissionPolicy.requiresRuntimePermission(32))
        assertTrue(NotificationPermissionPolicy.isGranted(32, permissionGranted = false))
        assertFalse(NotificationPermissionPolicy.shouldRequestOnEntry(32, permissionGranted = false, requestedBefore = false))
        assertFalse(NotificationPermissionPolicy.shouldRequestWhenEnabling(32, permissionGranted = false))
        assertEquals(
            NotificationPermissionAction.None,
            NotificationPermissionPolicy.actionWhenDenied(32, permissionGranted = false, requestedBefore = false, shouldShowRationale = false),
        )
    }

    @Test
    fun android13RequestsOnFirstEntryAndWhenEnabling() {
        assertTrue(NotificationPermissionPolicy.requiresRuntimePermission(33))
        assertFalse(NotificationPermissionPolicy.isGranted(33, permissionGranted = false))
        assertTrue(NotificationPermissionPolicy.shouldRequestOnEntry(33, permissionGranted = false, requestedBefore = false))
        assertFalse(NotificationPermissionPolicy.shouldRequestOnEntry(33, permissionGranted = false, requestedBefore = true))
        assertTrue(NotificationPermissionPolicy.shouldRequestOnEntry(33, permissionGranted = true, requestedBefore = false).not())
        assertTrue(NotificationPermissionPolicy.shouldRequestWhenEnabling(33, permissionGranted = false))
        assertFalse(NotificationPermissionPolicy.shouldRequestWhenEnabling(33, permissionGranted = true))
    }

    @Test
    fun deniedStateChoosesRequestOrSystemSettings() {
        assertEquals(
            NotificationPermissionAction.RequestPermission,
            NotificationPermissionPolicy.actionWhenDenied(33, permissionGranted = false, requestedBefore = false, shouldShowRationale = false),
        )
        assertEquals(
            NotificationPermissionAction.RequestPermission,
            NotificationPermissionPolicy.actionWhenDenied(33, permissionGranted = false, requestedBefore = true, shouldShowRationale = true),
        )
        assertEquals(
            NotificationPermissionAction.OpenSystemSettings,
            NotificationPermissionPolicy.actionWhenDenied(33, permissionGranted = false, requestedBefore = true, shouldShowRationale = false),
        )
    }

    @Test
    fun inFlightRequestDoesNotClaimSystemPromptIsUnavailable() {
        assertEquals(
            NotificationPermissionAction.RequestInFlight,
            NotificationPermissionPolicy.actionWhenDenied(
                33,
                permissionGranted = false,
                requestedBefore = true,
                shouldShowRationale = false,
                requestInFlight = true,
            ),
        )
    }

    @Test
    fun grantedPermissionNeedsNoAction() {
        assertEquals(
            NotificationPermissionAction.None,
            NotificationPermissionPolicy.actionWhenDenied(33, permissionGranted = true, requestedBefore = true, shouldShowRationale = false),
        )
        assertTrue(NotificationPermissionPolicy.isGranted(34, permissionGranted = true))
    }
}
