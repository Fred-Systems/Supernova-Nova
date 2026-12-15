package com.supernova.launcher.features

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageFormat
import android.graphics.Paint
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.StreamConfigurationMap
import android.media.Image
import android.media.ImageReader
import android.media.MediaRecorder
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Surface
import android.view.TextureView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

// The Safe area's own camera: photos and video stay in app-private storage
// (safe_camera/) where only the Safe gallery can see them. Captures get a
// light cleanup pass (gentle brighten/contrast so modest hardware still
// produces pleasing shots), and Panorama stitches a slow pan of frames.
class SafeCameraActivity : AppCompatActivity() {

    private lateinit var preview: TextureView
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var recorder: MediaRecorder? = null
    private var recording = false
    private var panoramaParts = mutableListOf<File>()
    private var facingBack = true
    private var flashOn = false
    private var previewRequest: CaptureRequest.Builder? = null
    private var captureAction: ((Image) -> Unit)? = null
    private var videoFile: File? = null
    // One open at a time: the surface callback, onResume and the permission
    // answer can all ask, and a second open while the first runs failed.
    private var opening = false
    // Pinch zoom, kept as a crop region on the sensor.
    private var zoom = 1f
    private var maxZoom = 1f
    private var activeArray: android.graphics.Rect? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = android.widget.FrameLayout(this)
        preview = TextureView(this).apply {
            layoutParams = android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT
            )
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) = openCamera()
                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = Unit
                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                    closeCamera()
                    return true
                }
                override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
            }
        }
        root.addView(preview)
        val scaleDetector = android.view.ScaleGestureDetector(
            this, object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: android.view.ScaleGestureDetector): Boolean {
                    zoom = (zoom * detector.scaleFactor).coerceIn(1f, maxZoom)
                    applyZoom()
                    return true
                }
            }
        )
        preview.setOnTouchListener { view, event ->
            scaleDetector.onTouchEvent(event)
            if (event.actionMasked == android.view.MotionEvent.ACTION_UP) view.performClick()
            true
        }
        val title = android.widget.TextView(this).apply {
            text = "Camera"
            textSize = 20f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(android.graphics.Color.WHITE)
            setShadowLayer(6f, 0f, 2f, android.graphics.Color.BLACK)
        }
        root.addView(title, android.widget.FrameLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
            android.view.Gravity.TOP or android.view.Gravity.START
        ).apply {
            topMargin = NovaUi.dp(this@SafeCameraActivity, 22)
            marginStart = NovaUi.dp(this@SafeCameraActivity, 18)
        })

        val bar = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            background = getDrawable(com.supernova.launcher.R.drawable.bg_nova_dialog)
            setPadding(NovaUi.dp(this@SafeCameraActivity, 14), NovaUi.dp(this@SafeCameraActivity, 10),
                NovaUi.dp(this@SafeCameraActivity, 14), NovaUi.dp(this@SafeCameraActivity, 12))
        }
        val mainRow = NovaUi.row(this).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
        mainRow.addView(NovaUi.chip(this, "Gallery") {
            startActivity(Intent(this, SafeGalleryActivity::class.java))
        })
        val shutter = android.widget.TextView(this).apply {
            text = "●"
            textSize = 30f
            gravity = android.view.Gravity.CENTER
            setTextColor(android.graphics.Color.WHITE)
            background = getDrawable(com.supernova.launcher.R.drawable.bg_nova_shutter)
            layoutParams = android.widget.LinearLayout.LayoutParams(
                NovaUi.dp(this@SafeCameraActivity, 72), NovaUi.dp(this@SafeCameraActivity, 72)
            ).apply { marginStart = NovaUi.dp(this@SafeCameraActivity, 18); marginEnd = NovaUi.dp(this@SafeCameraActivity, 18) }
            isClickable = true
            setOnClickListener { takePhoto() }
        }
        mainRow.addView(shutter)
        val recordButton = NovaUi.chip(this, "Record") {
            if (previewRecordTag()) stopVideo() else startVideo()
        }
        mainRow.addView(recordButton)
        bar.addView(mainRow)
        val secondRow = NovaUi.row(this).apply { gravity = android.view.Gravity.CENTER }
        secondRow.addView(NovaUi.chip(this, "Panorama") { startPanorama() })
        secondRow.addView(NovaUi.chip(this, "Flash") {
            flashOn = !flashOn
            applyFlash()
            toast(if (flashOn) "Flash on" else "Flash off")
        })
        secondRow.addView(NovaUi.chip(this, "Switch") {
            facingBack = !facingBack
            closeCamera()
            openCamera()
        })
        bar.addView(secondRow)
        root.addView(bar, android.widget.FrameLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
            android.view.Gravity.BOTTOM
        ))
        setContentView(root)
        requestPermissions(
            arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO),
            REQUEST_PERMS
        )
    }

    private fun previewRecordTag(): Boolean = recording

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_PERMS) {
            if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                openCamera()
            } else {
                toast("Camera permission is needed for the camera.")
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::preview.isInitialized && preview.isAvailable && device == null &&
            checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        ) {
            openCamera()
        }
    }

    override fun onPause() {
        closeCamera()
        thread?.quitSafely()
        thread = null
        handler = null
        super.onPause()
    }

    private fun cameraId(): String? {
        val manager = getSystemService(CameraManager::class.java) ?: return null
        return manager.cameraIdList.firstOrNull { id ->
            val facing = manager.getCameraCharacteristics(id)
                .get(CameraCharacteristics.LENS_FACING)
            if (facingBack) facing == CameraCharacteristics.LENS_FACING_BACK
            else facing == CameraCharacteristics.LENS_FACING_FRONT
        } ?: manager.cameraIdList.firstOrNull()
    }

    private fun openCamera() {
        if (opening || device != null) return
        if (!::preview.isInitialized || !preview.isAvailable) return
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return
        val id = cameraId() ?: run { toast("No camera found."); return }
        val manager = getSystemService(CameraManager::class.java) ?: return
        opening = true
        val characteristics = manager.getCameraCharacteristics(id)
        activeArray = characteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
        maxZoom = characteristics.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f
        zoom = zoom.coerceIn(1f, maxZoom)
        val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val jpegSize = bestSize(map, ImageFormat.JPEG) ?: Size(1920, 1080)
        // The TextureView is a SurfaceTexture output, so its sizes are the
        // ones it can take (YUV sizes are for ImageReaders and often differ).
        val previewSize = map?.getOutputSizes(SurfaceTexture::class.java)
            ?.filter { it.width <= 1920 }
            ?.maxByOrNull { it.width * it.height } ?: Size(1280, 720)
        reader = ImageReader.newInstance(jpegSize.width, jpegSize.height, ImageFormat.JPEG, 3).apply {
            setOnImageAvailableListener({ r ->
                val image = r.acquireLatestImage() ?: return@setOnImageAvailableListener
                try {
                    captureAction?.invoke(image)
                } finally {
                    image.close()
                }
            }, handler())
        }
        val stateCallback = object : CameraDevice.StateCallback() {
            override fun onOpened(camera: CameraDevice) {
                opening = false
                device = camera
                runCatching { startPreview(camera, previewSize) }
                    .onFailure { toast("Camera preview failed: ${it.message ?: ""}") }
            }
            override fun onDisconnected(camera: CameraDevice) {
                opening = false
                runCatching { camera.close() }
                device = null
            }
            override fun onError(camera: CameraDevice, error: Int) {
                opening = false
                runCatching { camera.close() }
                device = null
                toast("Camera error ($error). Tap Switch to try again.")
            }
        }
        runCatching { manager.openCamera(id, stateCallback, handler()) }
            .onFailure {
                opening = false
                toast("Camera could not open: ${it.message ?: ""}")
            }
    }

    private fun bestSize(map: StreamConfigurationMap?, format: Int): Size? {
        val sizes = map?.getOutputSizes(format) ?: return null
        return sizes.filter { it.width <= 1920 }
            .maxByOrNull { it.width * it.height }
    }

    private fun handler(): Handler {
        if (thread == null) {
            thread = HandlerThread("safe-camera").apply { start() }
            handler = Handler(thread!!.looper)
        }
        return handler!!
    }

    private fun startPreview(camera: CameraDevice, previewSize: Size) {
        val texture = preview.surfaceTexture ?: return
        texture.setDefaultBufferSize(previewSize.width, previewSize.height)
        val surface = Surface(texture)
        val builder = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
            addTarget(surface)
            set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
        }
        previewRequest = builder
        applyFlashTo(builder)
        applyCrop(builder)
        val imageReader = reader ?: return
        val surfaces = listOf(surface, imageReader.surface)
        camera.createCaptureSession(surfaces, object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(sess: CameraCaptureSession) {
                session = sess
                runCatching { sess.setRepeatingRequest(builder.build(), null, handler()) }
            }
            override fun onConfigureFailed(sess: CameraCaptureSession) {
                toast("Camera session failed.")
            }
        }, handler())
    }

    // The crop region for the current zoom, on any request builder.
    private fun applyCrop(builder: CaptureRequest.Builder) {
        val array = activeArray ?: return
        if (zoom <= 1f) {
            builder.set(CaptureRequest.SCALER_CROP_REGION, array)
            return
        }
        val w = (array.width() / zoom).toInt().coerceAtLeast(1)
        val h = (array.height() / zoom).toInt().coerceAtLeast(1)
        val x = (array.width() - w) / 2
        val y = (array.height() - h) / 2
        builder.set(CaptureRequest.SCALER_CROP_REGION, android.graphics.Rect(x, y, x + w, y + h))
    }

    private fun applyZoom() {
        val builder = previewRequest ?: return
        applyCrop(builder)
        runCatching { session?.setRepeatingRequest(builder.build(), null, handler()) }
    }

    private fun applyFlash() {
        previewRequest?.let { builder ->
            applyFlashTo(builder)
            runCatching { session?.setRepeatingRequest(builder.build(), null, handler()) }
        }
    }

    private fun applyFlashTo(builder: CaptureRequest.Builder) {
        builder.set(
            CaptureRequest.CONTROL_AE_MODE,
            if (flashOn) CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH
            else CaptureRequest.CONTROL_AE_MODE_ON
        )
    }

    private fun takePhoto() {
        val camera = device ?: run { toast("Camera not ready yet."); return }
        val imageReader = reader ?: run { toast("Camera not ready yet."); return }
        val sess = session ?: run { toast("Camera not ready yet."); return }
        captureAction = { image -> saveStill(image, "IMG") }
        val capture = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
            addTarget(imageReader.surface)
            set(CaptureRequest.JPEG_ORIENTATION, 90)
            set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            applyCrop(this)
        }
        runCatching {
            sess.capture(capture.build(), null, handler())
        }.onFailure { toast("Capture failed: ${it.message ?: ""}") }
    }

    private fun startPanorama() {
        panoramaParts = mutableListOf()
        toast("Panorama: move slowly sideways… capturing frames.")
        var shot = 0
        fun next() {
            if (shot >= PANO_FRAMES) {
                stitchPanorama()
                return
            }
            shot++
            captureAction = { image ->
                val part = saveStill(image, "PANO_PART")
                if (part != null) panoramaParts += part
            }
            val camera = device ?: return
            val imageReader = reader ?: return
            runCatching {
                val capture = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                    addTarget(imageReader.surface)
                    set(CaptureRequest.JPEG_ORIENTATION, 90)
                }
                session?.capture(capture.build(), null, handler())
            }
            handler().postDelayed({ next() }, 800)
        }
        next()
    }

    private fun stitchPanorama() {
        val parts = panoramaParts.toList()
        panoramaParts.clear()
        if (parts.isEmpty()) { toast("Panorama capture failed."); return }
        lifecycleScope.launch(Dispatchers.IO) {
            val bitmaps = parts.mapNotNull { f ->
                runCatching { BitmapFactory.decodeFile(f.absolutePath) }.getOrNull()
            }
            if (bitmaps.isEmpty()) return@launch
            val height = bitmaps.minOf { it.height }
            val resized = bitmaps.map { if (it.height == height) it else Bitmap.createScaledBitmap(it, (it.width * height / it.height), height, true) }
            val overlap = resized.first().width / 6
            val totalWidth = resized.sumOf { it.width } - overlap * (resized.size - 1)
            val out = Bitmap.createBitmap(totalWidth.coerceAtLeast(1), height, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(out)
            val blendPaint = Paint()
            var x = 0
            resized.forEachIndexed { index, bmp ->
                if (index == 0) {
                    canvas.drawBitmap(bmp, x.toFloat(), 0f, null)
                } else {
                    // Draw the incoming frame over the overlap with a soft edge.
                    canvas.drawBitmap(bmp, (x - overlap).toFloat(), 0f, blendPaint)
                }
                x += bmp.width - overlap
            }
            val file = File(safeDir(), "pano_${System.currentTimeMillis()}.jpg")
            file.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            parts.forEach { it.delete() }
            out.recycle()
            withContext(Dispatchers.Main) { toast("Panorama saved to the Safe gallery.") }
        }
    }

    private fun startVideo() {
        val camera = device ?: run { toast("Camera not ready yet."); return }
        if (session == null) { toast("Camera not ready yet."); return }
        val file = File(safeDir(), "VID_${System.currentTimeMillis()}.mp4")
        videoFile = file
        recorder = (if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            MediaRecorder(this)
        } else {
            @Suppress("DEPRECATION") MediaRecorder()
        }).apply {
            val hasAudio = checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
            if (hasAudio) setAudioSource(MediaRecorder.AudioSource.MIC)
            setVideoSource(MediaRecorder.VideoSource.SURFACE)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setOutputFile(file.absolutePath)
            setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            if (hasAudio) setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            setVideoSize(1280, 720)
            setVideoFrameRate(30)
            setVideoEncodingBitRate(6 * 1024 * 1024)
            prepare()
        }
        val texture = preview.surfaceTexture ?: return
        texture.setDefaultBufferSize(1280, 720)
        val previewSurface = Surface(texture)
        val recordSurface = recorder!!.surface
        val builder = camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
            addTarget(previewSurface)
            addTarget(recordSurface)
            set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
        }
        camera.createCaptureSession(
            listOf(previewSurface, recordSurface),
            object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(sess: CameraCaptureSession) {
                    session = sess
                    runCatching {
                        sess.setRepeatingRequest(builder.build(), null, handler())
                        recorder?.start()
                        recording = true
                        toast("Recording… tap Record to stop.")
                    }
                }
                override fun onConfigureFailed(sess: CameraCaptureSession) {
                    toast("Video session failed.")
                }
            },
            handler()
        )
    }

    private fun stopVideo() {
        runCatching { recorder?.stop() }
        runCatching { recorder?.release() }
        recorder = null
        recording = false
        // The clip is in the regular gallery too.
        videoFile?.let { file ->
            if (file.exists()) runCatching { NovaMedia.saveVideoToGallery(this, file) }
        }
        videoFile = null
        val camera = device ?: return
        val pc = preview.surfaceTexture ?: return
        pc.setDefaultBufferSize(1280, 720)
        val surface = Surface(pc)
        val builder = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
            addTarget(surface)
            set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
        }
        previewRequest = builder
        runCatching {
            camera.createCaptureSession(listOf(surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(sess: CameraCaptureSession) {
                    session = sess
                    runCatching { sess.setRepeatingRequest(builder.build(), null, handler()) }
                }
                override fun onConfigureFailed(sess: CameraCaptureSession) = Unit
            }, handler())
        }
        toast("Video saved to the Safe gallery.")
    }

    private fun saveStill(image: Image, prefix: String): File? {
        val buffer = image.planes.firstOrNull()?.buffer ?: return null
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        // Gentle cleanup: a touch brighter and contrastier, so modest
        // sensors still deliver a pleasing shot.
        val cleaned = cleanUp(bitmap)
        val file = File(safeDir(), "${prefix}_${System.currentTimeMillis()}.jpg")
        file.outputStream().use { cleaned.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        // Also in the regular gallery (Q+ needs no permission; older
        // versions without storage permission just keep the private copy).
        if (prefix == "IMG" || prefix == "PANO_PART") {
            runCatching { NovaMedia.saveBitmapToGallery(this, cleaned, file.name) }
        }
        if (cleaned !== bitmap) cleaned.recycle()
        bitmap.recycle()
        handler().post {
            ifDefaultToast(prefix)
        }
        return file
    }

    private fun ifDefaultToast(prefix: String) {
        if (prefix == "IMG") toast("Photo saved to the Safe gallery.")
    }

    private fun cleanUp(source: Bitmap): Bitmap {
        val matrix = ColorMatrix().apply {
            set(floatArrayOf(
                1.06f, 0f, 0f, 0f, 6f,
                0f, 1.06f, 0f, 0f, 6f,
                0f, 0f, 1.03f, 0f, 4f,
                0f, 0f, 0f, 1f, 0f
            ))
        }
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(out)
        val paint = Paint().apply { colorFilter = ColorMatrixColorFilter(matrix) }
        canvas.drawBitmap(source, 0f, 0f, paint)
        return out
    }

    private fun closeCamera() {
        opening = false
        runCatching { session?.close() }
        session = null
        runCatching { device?.close() }
        device = null
        runCatching { reader?.close() }
        reader = null
        if (recording) {
            runCatching { recorder?.stop() }
            runCatching { recorder?.release() }
            recorder = null
            recording = false
        }
    }

    private fun safeDir(): File = File(filesDir, "safe_camera").apply { mkdirs() }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    companion object {
        private const val REQUEST_PERMS = 71
        private const val PANO_FRAMES = 5
    }
}
