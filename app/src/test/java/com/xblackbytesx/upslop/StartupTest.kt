// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Starts the real Application, as a phone does (the screenshot tests use a
 * plain one), and checks the merged manifest: permissions, the sign-in
 * redirect, and that nothing leaves through Android backups.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], application = UpSlopApp::class)
class StartupTest {

    @Test fun `the real application starts and builds its graph`() {
        val app = RuntimeEnvironment.getApplication() as UpSlopApp
        assertNotNull(app.graph.auth)
        assertNotNull(app.graph.imageLoader)
    }

    @Test fun `only the permissions UpSlop needs`() {
        val app = RuntimeEnvironment.getApplication()
        val info = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
        val requested = info.requestedPermissions.orEmpty().toSet()
        assertTrue(Manifest.permission.INTERNET in requested)
        assertTrue(Manifest.permission.ACCESS_NETWORK_STATE in requested)
        val allowed = setOf(
            Manifest.permission.INTERNET,
            Manifest.permission.ACCESS_NETWORK_STATE,
            // Inbox alerts (decision 33).
            Manifest.permission.POST_NOTIFICATIONS,
            Manifest.permission.RECEIVE_BOOT_COMPLETED,
        )
        val unexpected = requested - allowed -
            // Added by androidx (profileinstaller, core) for their own receivers.
            requested.filter { it.endsWith(".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION") }.toSet()
        assertEquals(emptySet<String>(), unexpected)
    }

    @Test fun `the sign-in redirect opens UpSlop`() {
        val app = RuntimeEnvironment.getApplication()
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("upslop://auth?state=x&code=y")).addCategory(Intent.CATEGORY_BROWSABLE)
        val match = app.packageManager.queryIntentActivities(intent, 0)
        assertTrue(match.any { it.activityInfo.name == MainActivity::class.java.name })
    }

    @Test fun `android backup is off`() {
        val app = RuntimeEnvironment.getApplication()
        assertFalse(app.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_ALLOW_BACKUP != 0)
    }
}
