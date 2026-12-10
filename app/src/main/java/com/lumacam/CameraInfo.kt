package com.lumacam

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import kotlin.math.sqrt

object CameraInfo {

    fun report(context: Context): String {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val sb = StringBuilder()
        sb.append("${Build.MANUFACTURER} ${Build.MODEL}\n")
        sb.append("Android ${Build.VERSION.RELEASE}\n")

        val listed = manager.cameraIdList.toList()
        sb.append("ID resmi: ${listed.joinToString()}\n")

        for (id in listed) {
            describe(manager, id, sb)
        }

        sb.append("\n--- ID tersembunyi ---\n")
        var found = 0
        for (n in 0..120) {
            val id = n.toString()
            if (id in listed) continue
            try {
                manager.getCameraCharacteristics(id)
            } catch (e: Throwable) {
                continue
            }
            found++
            sb.append("(tersembunyi)")
            describe(manager, id, sb)
        }
        if (found == 0) sb.append("Tidak ada\n")

        return sb.toString()
    }

    private fun describe(manager: CameraManager, id: String, sb: StringBuilder) {
        try {
            val c = manager.getCameraCharacteristics(id)

            val facing = when (c.get(CameraCharacteristics.LENS_FACING)) {
                CameraCharacteristics.LENS_FACING_BACK -> "belakang"
                CameraCharacteristics.LENS_FACING_FRONT -> "depan"
                else -> "lain"
            }

            val level = when (c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)) {
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
                else -> "EXTERNAL"
            }

            val focal = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
                ?.firstOrNull()
            val size = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
            val equiv = if (focal != null && size != null) {
                val diag = sqrt(size.width * size.width + size.height * size.height)
                if (diag > 0f) "%.0f mm".format(focal * 43.27f / diag) else "?"
            } else "?"

            val torch = c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            val zoom = c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
            val physical = c.physicalCameraIds

            sb.append("\nKamera $id ($facing)\n")
            sb.append("  Level: $level\n")
            sb.append("  Setara: $equiv\n")
            sb.append("  Flash/torch: ${if (torch) "ada" else "tidak"}\n")
            if (zoom != null) {
                sb.append("  Zoom: ${zoom.lower}x - ${zoom.upper}x\n")
            }
            if (physical.isNotEmpty()) {
                sb.append("  Lensa fisik: ${physical.joinToString()}\n")
            }
        } catch (e: Throwable) {
            sb.append("\nKamera $id: gagal dibaca\n")
        }
    }
}
