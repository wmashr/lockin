package com.lockin.studyguard.blocker

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 1. Flip-to-Focus Sensor Controller (Accelerometer + Proximity):
 *    - Put tablet/phone face-down on desk for 2.5s -> triggers onFlippedFaceDown()
 *    - Pick it back up face-up for 1.5s -> triggers onPickedUpFaceUp()
 *    Uses almost zero battery and prevents accidental counting while holding the device.
 */
class FlipToFocusController(
    private val context: Context,
    private val onFlippedFaceDown: () -> Unit,
    private val onPickedUpFaceUp: () -> Unit,
) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private var running = false
    private var faceDownSinceMs = 0L
    private var faceUpSinceMs = 0L
    private var isCurrentlyFaceDown = false
    private var proximityNear = true // Default true for tablets without a proximity sensor

    fun start() {
        if (running || sensorManager == null) return
        val accel = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        val prox = sensorManager.getDefaultSensor(Sensor.TYPE_PROXIMITY)
        proximityNear = (prox == null)
        sensorManager.registerListener(this, accel, SensorManager.SENSOR_DELAY_NORMAL)
        if (prox != null) {
            sensorManager.registerListener(this, prox, SensorManager.SENSOR_DELAY_NORMAL)
        }
        running = true
    }

    fun stop() {
        if (!running) return
        sensorManager?.unregisterListener(this)
        running = false
        faceDownSinceMs = 0L
        faceUpSinceMs = 0L
        isCurrentlyFaceDown = false
    }

    override fun onSensorChanged(event: SensorEvent?) {
        val ev = event ?: return
        val now = System.currentTimeMillis()
        when (ev.sensor.type) {
            Sensor.TYPE_PROXIMITY -> {
                val maxRange = ev.sensor.maximumRange
                proximityNear = ev.values[0] < (maxRange.coerceAtMost(5f))
            }
            Sensor.TYPE_ACCELEROMETER -> {
                val z = ev.values[2]
                val flatFaceDown = z < -8.2f && proximityNear
                val pickedUp = z > -4.5f

                if (flatFaceDown) {
                    faceUpSinceMs = 0L
                    if (!isCurrentlyFaceDown) {
                        if (faceDownSinceMs == 0L) faceDownSinceMs = now
                        if (now - faceDownSinceMs >= 2500L) {
                            isCurrentlyFaceDown = true
                            onFlippedFaceDown()
                        }
                    }
                } else if (pickedUp) {
                    faceDownSinceMs = 0L
                    if (isCurrentlyFaceDown) {
                        if (faceUpSinceMs == 0L) faceUpSinceMs = now
                        if (now - faceUpSinceMs >= 1500L) {
                            isCurrentlyFaceDown = false
                            onPickedUpFaceUp()
                        }
                    }
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}

/**
 * 2. 100% On-Device Desk Presence Monitor using Camera2 Hardware Face Detection
 *    (STATISTICS_FACE_DETECT_MODE_SIMPLE).
 *    - Zero video or photos ever saved or uploaded.
 *    - Detects whether student is seated at desk; if absent > 2 minutes, Paper Study auto-pauses.
 */
class CameraDeskPresenceMonitor(private val context: Context) {

    private val _studentPresent = MutableStateFlow(true)
    val studentPresent: StateFlow<Boolean> = _studentPresent.asStateFlow()

    @Volatile
    var lastFaceSeenMs: Long = System.currentTimeMillis()
        private set

    private var active = false
    private var bgThread: HandlerThread? = null
    private var bgHandler: Handler? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var dummyTexture: SurfaceTexture? = null
    private var dummySurface: Surface? = null

    fun isCameraPermissionGranted(): Boolean {
        return ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission")
    fun start() {
        if (active || !isCameraPermissionGranted()) return
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return
        val frontId = runCatching {
            cm.cameraIdList.firstOrNull { id ->
                val chars = cm.getCameraCharacteristics(id)
                chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
            }
        }.getOrNull() ?: return

        active = true
        lastFaceSeenMs = System.currentTimeMillis()
        _studentPresent.value = true

        bgThread = HandlerThread("LockInDeskPresence").apply { start() }
        bgHandler = Handler(bgThread!!.looper)

        runCatching {
            cm.openCamera(
                frontId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        if (!active) {
                            camera.close()
                            return
                        }
                        cameraDevice = camera
                        startFaceDetectSession(camera)
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        stop()
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        stop()
                    }
                },
                bgHandler,
            )
        }.onFailure { stop() }
    }

    private fun startFaceDetectSession(camera: CameraDevice) {
        val handler = bgHandler ?: return
        val tex = SurfaceTexture(11).apply { setDefaultBufferSize(320, 240) }
        val surf = Surface(tex)
        dummyTexture = tex
        dummySurface = surf

        @Suppress("DEPRECATION")
        runCatching {
            camera.createCaptureSession(
                listOf(surf),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (!active) {
                            session.close()
                            return
                        }
                        captureSession = session
                        runCatching {
                            val builder = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                addTarget(surf)
                                set(
                                    CaptureRequest.STATISTICS_FACE_DETECT_MODE,
                                    CaptureRequest.STATISTICS_FACE_DETECT_MODE_SIMPLE,
                                )
                            }
                            session.setRepeatingRequest(
                                builder.build(),
                                object : CameraCaptureSession.CaptureCallback() {
                                    override fun onCaptureCompleted(
                                        session: CameraCaptureSession,
                                        request: CaptureRequest,
                                        result: TotalCaptureResult,
                                    ) {
                                        val faces = result.get(CaptureResult.STATISTICS_FACES)
                                        val now = System.currentTimeMillis()
                                        if (faces != null && faces.isNotEmpty()) {
                                            lastFaceSeenMs = now
                                            _studentPresent.value = true
                                        } else if (now - lastFaceSeenMs > 120_000L) {
                                            // Absent from desk > 2 minutes -> pause Paper Study!
                                            _studentPresent.value = false
                                        }
                                    }
                                },
                                handler,
                            )
                        }
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        stop()
                    }
                },
                handler,
            )
        }.onFailure { stop() }
    }

    fun stop() {
        active = false
        runCatching { captureSession?.close() }
        runCatching { cameraDevice?.close() }
        runCatching { dummySurface?.release() }
        runCatching { dummyTexture?.release() }
        runCatching { bgThread?.quitSafely() }
        captureSession = null
        cameraDevice = null
        dummySurface = null
        dummyTexture = null
        bgThread = null
        bgHandler = null
        _studentPresent.value = true
    }
}
