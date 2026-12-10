package com.lumacam

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.os.Bundle
import android.provider.MediaStore
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import com.lumacam.databinding.ActivityMainBinding
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

@OptIn(ExperimentalCamera2Interop::class)
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var provider: ProcessCameraProvider? = null
    private var imageCapture: ImageCapture? = null

    private var ultraId: String? = null
    private var mainId: String? = null
    private var teleId: String? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startCamera()
        } else {
            Toast.makeText(this, "Izin kamera diperlukan", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnShutter.setOnClickListener { takePhoto() }
        binding.btnInfo.setOnClickListener { showInfo() }

        val granted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED

        if (granted) startCamera()
        else permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    private fun showInfo() {
        val text = try {
            CameraInfo.report(this)
        } catch (e: Exception) {
            "Gagal membaca info kamera: ${e.message}"
        }
        AlertDialog.Builder(this)
            .setTitle("Info kamera")
            .setMessage(text)
            .setPositiveButton("Tutup", null)
            .setNeutralButton("Salin") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("LumaCam info", text))
                Toast.makeText(this, "Tersalin", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun startCamera() {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            val p = providerFuture.get()
            provider = p
            detectLenses(p)

            binding.btnLens05.visibility = if (ultraId != null) android.view.View.VISIBLE else android.view.View.GONE
            binding.btnLens2.visibility = if (teleId != null) android.view.View.VISIBLE else android.view.View.GONE

            binding.btnLens05.setOnClickListener { ultraId?.let { id -> bindLens(selectorFor(id), binding.btnLens05) } }
            binding.btnLens2.setOnClickListener { teleId?.let { id -> bindLens(selectorFor(id), binding.btnLens2) } }
            binding.btnLens1.setOnClickListener { bindMain() }

            bindMain()
        }, ContextCompat.getMainExecutor(this))
    }

    private fun detectLenses(p: ProcessCameraProvider) {
        val backs = p.availableCameraInfos.mapNotNull { info ->
            val c2 = Camera2CameraInfo.from(info)
            val facing = c2.getCameraCharacteristic(CameraCharacteristics.LENS_FACING)
            if (facing != CameraCharacteristics.LENS_FACING_BACK) return@mapNotNull null
            val focal = c2.getCameraCharacteristic(
                CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS
            )?.firstOrNull() ?: return@mapNotNull null
            val size = c2.getCameraCharacteristic(
                CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE
            ) ?: return@mapNotNull null
            val diag = sqrt(size.width * size.width + size.height * size.height)
            if (diag <= 0f) return@mapNotNull null
            val equiv = focal * 43.27f / diag
            Pair(c2.cameraId, equiv)
        }

        ultraId = backs.filter { it.second < 20f }.minByOrNull { it.second }?.first
        mainId = backs.filter { it.second in 20f..40f }.minByOrNull { abs(it.second - 26f) }?.first
        teleId = backs.filter { it.second in 45f..70f }.minByOrNull { abs(it.second - 52f) }?.first
    }

    private fun selectorFor(id: String): CameraSelector =
        CameraSelector.Builder()
            .addCameraFilter { infos ->
                infos.filter { Camera2CameraInfo.from(it).cameraId == id }
            }
            .build()

    private fun bindMain() {
        val id = mainId
        val selector = if (id != null) selectorFor(id) else CameraSelector.DEFAULT_BACK_CAMERA
        bindLens(selector, binding.btnLens1)
    }

    private fun bindLens(selector: CameraSelector, active: TextView) {
        val p = provider ?: return
        val preview = Preview.Builder().build().also {
            it.setSurfaceProvider(binding.viewFinder.surfaceProvider)
        }
        val capture = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .build()
        try {
            p.unbindAll()
            p.bindToLifecycle(this, selector, preview, capture)
            imageCapture = capture
            highlight(active)
        } catch (e: Exception) {
            Toast.makeText(this, "Gagal membuka lensa", Toast.LENGTH_LONG).show()
        }
    }

    private fun highlight(active: TextView) {
        listOf(binding.btnLens05, binding.btnLens1, binding.btnLens2).forEach {
            it.setTextColor(
                if (it == active) 0xFFFFD60A.toInt() else 0xFFFFFFFF.toInt()
            )
        }
    }

    private fun takePhoto() {
        val capture = imageCapture ?: return
        val name = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
            .format(System.currentTimeMillis())
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "LumaCam_$name")
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/LumaCam")
        }
        val options = ImageCapture.OutputFileOptions.Builder(
            contentResolver,
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            values
        ).build()

        capture.takePicture(
            options,
            ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    Toast.makeText(this@MainActivity, "Foto tersimpan", Toast.LENGTH_SHORT).show()
                }

                override fun onError(exc: ImageCaptureException) {
                    Toast.makeText(this@MainActivity, "Gagal menyimpan foto", Toast.LENGTH_LONG).show()
                }
            }
        )
    }
}
