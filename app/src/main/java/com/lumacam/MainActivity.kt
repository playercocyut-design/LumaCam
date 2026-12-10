package com.lumacam

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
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
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null

    private val handler = Handler(Looper.getMainLooper())
    private var liveOn = true
    private var flashOn = false
    private var busy = false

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

        binding.btnShutter.setOnClickListener { onShutter() }
        binding.btnInfo.setOnClickListener { showInfo() }
        binding.btnLive.setOnClickListener { toggleLive() }
        binding.btnFlash.setOnClickListener { toggleFlash() }

        val granted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED

        if (granted) startCamera()
        else permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    override fun onStop() {
        super.onStop()
        handler.removeCallbacksAndMessages(null)
        recording?.stop()
        recording = null
        camera?.cameraControl?.enableTorch(false)
        binding.liveIndicator.visibility = View.GONE
        busy = false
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

    private fun toggleLive() {
        if (videoCapture == null) {
            Toast.makeText(this, "Live Photo tidak didukung di lensa ini", Toast.LENGTH_SHORT).show()
            return
        }
        liveOn = !liveOn
        updateLiveButton()
    }

    private fun updateLiveButton() {
        if (videoCapture == null) {
            binding.btnLive.text = "LIVE N/A"
            binding.btnLive.setTextColor(0xFF888888.toInt())
            return
        }
        binding.btnLive.text = if (liveOn) "LIVE ON" else "LIVE OFF"
        binding.btnLive.setTextColor(if (liveOn) 0xFFFFD60A.toInt() else 0xFFFFFFFF.toInt())
    }

    private fun toggleFlash() {
        val hasFlash = camera?.cameraInfo?.hasFlashUnit() == true
        if (!hasFlash) {
            Toast.makeText(this, "Flash tidak tersedia di lensa ini", Toast.LENGTH_SHORT).show()
            return
        }
        flashOn = !flashOn
        updateFlashButton()
    }

    private fun updateFlashButton() {
        binding.btnFlash.text = if (flashOn) "FLASH ON" else "FLASH OFF"
        binding.btnFlash.setTextColor(if (flashOn) 0xFFFFD60A.toInt() else 0xFFFFFFFF.toInt())
    }

    private fun startCamera() {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            val p = providerFuture.get()
            provider = p
            detectLenses(p)

            binding.btnLens05.visibility = if (ultraId != null) View.VISIBLE else View.GONE
            binding.btnLens2.visibility = if (teleId != null) View.VISIBLE else View.GONE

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
        if (busy) return

        val preview = Preview.Builder().build().also {
            it.setSurfaceProvider(binding.viewFinder.surfaceProvider)
        }
        val capture = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .build()
        val recorder = Recorder.Builder()
            .setQualitySelector(
                QualitySelector.from(
                    Quality.FHD,
                    FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)
                )
            )
            .build()
        val video = VideoCapture.withOutput(recorder)

        var cam: Camera? = null
        var videoUsed: VideoCapture<Recorder>? = video
        try {
            p.unbindAll()
            cam = p.bindToLifecycle(this, selector, preview, capture, video)
        } catch (e: Exception) {
            videoUsed = null
            try {
                p.unbindAll()
                cam = p.bindToLifecycle(this, selector, preview, capture)
            } catch (e2: Exception) {
                Toast.makeText(this, "Gagal membuka lensa", Toast.LENGTH_LONG).show()
                return
            }
        }

        camera = cam
        imageCapture = capture
        videoCapture = videoUsed
        highlight(active)
        updateLiveButton()

        if (cam?.cameraInfo?.hasFlashUnit() != true) flashOn = false
        updateFlashButton()
    }

    private fun highlight(active: TextView) {
        listOf(binding.btnLens05, binding.btnLens1, binding.btnLens2).forEach {
            it.setTextColor(
                if (it == active) 0xFFFFD60A.toInt() else 0xFFFFFFFF.toInt()
            )
        }
    }

    private fun timestamp(): String =
        SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(System.currentTimeMillis())

    private fun onShutter() {
        if (busy) return
        if (liveOn && videoCapture != null) takeLive() else takePhoto(timestamp(), false)
    }

    private fun takeLive() {
        busy = true
        val name = timestamp()
        val torch = flashOn && camera?.cameraInfo?.hasFlashUnit() == true

        if (torch) camera?.cameraControl?.enableTorch(true)
        binding.liveIndicator.visibility = View.VISIBLE

        handler.postDelayed({ startRecording(name) }, 250)
        handler.postDelayed({ takePhoto(name, true) }, 1000)
        handler.postDelayed({
            recording?.stop()
            if (torch) camera?.cameraControl?.enableTorch(false)
            binding.liveIndicator.visibility = View.GONE
            busy = false
        }, 3250)
    }

    private fun startRecording(name: String) {
        val vc = videoCapture ?: return
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "LumaCam_${name}_live")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/LumaCam")
        }
        val options = MediaStoreOutputOptions.Builder(
            contentResolver,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        ).setContentValues(values).build()

        recording = vc.output
            .prepareRecording(this, options)
            .start(ContextCompat.getMainExecutor(this)) { event ->
                if (event is VideoRecordEvent.Finalize) {
                    recording = null
                    if (event.hasError()) {
                        Toast.makeText(this, "Gagal menyimpan video", Toast.LENGTH_LONG).show()
                    } else {
                        Toast.makeText(this, "Live Photo tersimpan", Toast.LENGTH_SHORT).show()
                    }
                }
            }
    }

    private fun takePhoto(name: String, inLive: Boolean) {
        val capture = imageCapture ?: return
        capture.flashMode = if (flashOn && !inLive) {
            ImageCapture.FLASH_MODE_ON
        } else {
            ImageCapture.FLASH_MODE_OFF
        }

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
                    if (!inLive) {
                        Toast.makeText(this@MainActivity, "Foto tersimpan", Toast.LENGTH_SHORT).show()
                    }
                }

                override fun onError(exc: ImageCaptureException) {
                    Toast.makeText(this@MainActivity, "Gagal menyimpan foto", Toast.LENGTH_LONG).show()
                }
            }
        )
    }
}
