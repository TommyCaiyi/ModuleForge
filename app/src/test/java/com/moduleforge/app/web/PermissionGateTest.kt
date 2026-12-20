package com.moduleforge.app.web

import android.Manifest
import android.webkit.PermissionRequest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PermissionGateTest {

    @Test
    fun `already granted permissions run immediately`() {
        var requested = false
        val gate = PermissionGate({ true }, { _, _ -> requested = true })
        var result: Boolean? = null
        gate.require(arrayOf(Manifest.permission.CAMERA)) { result = it }
        assertTrue(result == true)
        assertFalse(requested)
    }

    @Test
    fun `denied permissions report false`() {
        val gate = PermissionGate({ false }, { perms, callback ->
            callback(perms.associateWith { false })
        })
        var result: Boolean? = null
        gate.require(arrayOf(Manifest.permission.CAMERA)) { result = it }
        assertFalse(result!!)
    }

    @Test
    fun `partial grant counts as denied`() {
        val gate = PermissionGate({ false }, { perms, callback ->
            callback(perms.associateWith { it == Manifest.permission.CAMERA })
        })
        var result: Boolean? = null
        gate.require(MediaPermissions.locationPermissions()) { result = it }
        assertFalse(result!!)
    }

    @Test
    fun `web resources map to android permissions`() {
        val needed = MediaPermissions.androidPermissionsFor(
            arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE, PermissionRequest.RESOURCE_AUDIO_CAPTURE)
        )
        assertArrayEquals(
            arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO),
            needed,
        )
    }
}
