package com.moduleforge.app.web

import android.Manifest
import android.webkit.PermissionRequest

/** Web 的 PermissionRequest 资源与 Android 权限的对应关系。 */
object MediaPermissions {

    fun androidPermissionsFor(resources: Array<String>): Array<String> {
        val result = linkedSetOf<String>()
        resources.forEach { resource ->
            when (resource) {
                PermissionRequest.RESOURCE_VIDEO_CAPTURE -> result += Manifest.permission.CAMERA
                PermissionRequest.RESOURCE_AUDIO_CAPTURE -> result += Manifest.permission.RECORD_AUDIO
                else -> Unit
            }
        }
        return result.toTypedArray()
    }

    fun locationPermissions(): Array<String> = arrayOf(
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION,
    )
}
