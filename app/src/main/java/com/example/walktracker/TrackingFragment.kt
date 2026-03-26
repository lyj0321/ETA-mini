package com.example.walktracker

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import com.example.walktracker.databinding.FragmentTrackingBinding
import com.google.android.gms.location.*
import kotlin.math.sqrt

class TrackingFragment : Fragment(), SensorEventListener {

    private var _binding: FragmentTrackingBinding? = null
    private val binding get() = _binding!!

    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private var lastLocation: Location? = null
    private var segmentStartLocation: Location? = null
    private var segmentStartTime: Long = 0L

    private lateinit var sensorManager: SensorManager
    private var accelerometer: Sensor? = null
    private var stepCounter: Sensor? = null
    private var pressureSensor: Sensor? = null // [추가] 기압 센서 변수

    private var initialStepCount: Int = -1
    private var segmentStartStepCount: Int = 0
    private var currentStepCount: Int = 0

    private var smoothedAccel: Float = 0f
    private val alpha = 0.1f

    // [수정] 기압 기반 고도 관리를 위한 변수
    private var currentPressureAltitude: Double = 0.0
    private var segmentStartAltitude: Double = 0.0

    private var isTracking = false
    private var totalDistance = 0f
    private var segmentDistance = 0f
    private val segmentThreshold = 50f

    private lateinit var csvManager: CsvManager
    private var segmentCount = 0

    private val handler = android.os.Handler(Looper.getMainLooper())
    private var elapsedSeconds = 0L
    private var timerStartTime = 0L

    private val timerRunnable = object : Runnable {
        override fun run() {
            elapsedSeconds = (SystemClock.elapsedRealtime() - timerStartTime) / 1000
            updateTimerUI()
            handler.postDelayed(this, 1000)
        }
    }

    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            val location = result.lastLocation ?: return
            onNewLocation(location)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = FragmentTrackingBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        fusedLocationClient = LocationServices.getFusedLocationProviderClient(requireActivity())
        sensorManager = requireContext().getSystemService(Context.SENSOR_SERVICE) as SensorManager

        // 센서 초기화
        accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
        stepCounter = sensorManager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
        pressureSensor = sensorManager.getDefaultSensor(Sensor.TYPE_PRESSURE) // [추가]

        csvManager = CsvManager(requireContext())

        binding.btnStart.setOnClickListener { startTracking() }
        binding.btnStop.setOnClickListener { stopTracking() }
        binding.btnExport.setOnClickListener { exportData() }

        updateUI()
    }

    @SuppressLint("MissingPermission")
    private fun startTracking() {
        isTracking = true
        segmentCount = 0
        totalDistance = 0f
        segmentDistance = 0f
        initialStepCount = -1
        lastLocation = null
        segmentStartLocation = null

        timerStartTime = SystemClock.elapsedRealtime()
        handler.post(timerRunnable)

        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 2000L)
            .setMinUpdateDistanceMeters(1f)
            .build()
        fusedLocationClient.requestLocationUpdates(request, locationCallback, Looper.getMainLooper())

        // 센서 리스너 등록
        accelerometer?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
        stepCounter?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
        pressureSensor?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) } // [추가]

        updateUI()
        Toast.makeText(context, "트래킹 시작!", Toast.LENGTH_SHORT).show()
    }

    private fun stopTracking() {
        isTracking = false
        handler.removeCallbacks(timerRunnable)
        fusedLocationClient.removeLocationUpdates(locationCallback)
        sensorManager.unregisterListener(this)

        if (segmentDistance >= 10f) {
            saveSegment(isLastSegment = true)
        }

        updateUI()
        Toast.makeText(context, "트래킹 종료. 총 ${segmentCount}개 구간 저장됨", Toast.LENGTH_LONG).show()
    }

    private fun onNewLocation(location: Location) {
        // [수정] GPS 고도 대신 현재 기압 센서가 계산 중인 고도값을 사용
        val currentAlt = currentPressureAltitude

        if (lastLocation == null) {
            lastLocation = location
            segmentStartLocation = location
            segmentStartTime = SystemClock.elapsedRealtime()
            segmentStartAltitude = currentAlt // [수정] 기압 기반 시작 고도
            segmentStartStepCount = currentStepCount
            return
        }

        val distanceMoved = lastLocation!!.distanceTo(location)
        if (distanceMoved < 0.5f) return

        segmentDistance += distanceMoved
        totalDistance += distanceMoved
        lastLocation = location

        val currentSpeed = if (location.hasSpeed()) location.speed.toDouble()
        else distanceMoved.toDouble() / 2.0

        updateLiveUI(currentSpeed)

        if (segmentDistance >= segmentThreshold) {
            saveSegment(isLastSegment = false)

            // 다음 구간 초기화
            segmentDistance = 0f
            segmentStartLocation = location
            segmentStartTime = SystemClock.elapsedRealtime()
            segmentStartAltitude = currentAlt // [수정] 기압 기반 다음 시작 고도
            segmentStartStepCount = currentStepCount
        }
    }

    private fun saveSegment(isLastSegment: Boolean) {
        val endTime = SystemClock.elapsedRealtime()
        val durationMs = endTime - segmentStartTime
        val durationSec = durationMs / 1000.0

        if (durationSec <= 0) return

        val distance = if (isLastSegment) segmentDistance.toDouble() else segmentThreshold.toDouble()
        val avgSpeed = distance / durationSec
        val stepsTaken = currentStepCount - segmentStartStepCount
        val cadence = if (durationSec > 0) (stepsTaken / durationSec) * 60 else 0.0

        // [수정] 기압 기반 고도 차이 및 경사도 계산
        val altitudeDiff = currentPressureAltitude - segmentStartAltitude
        val gradient = if (distance > 0) (altitudeDiff / distance) * 100 else 0.0

        val segment = SegmentData(
            segmentId = ++segmentCount,
            distance = distance,
            durationSec = durationSec,
            avgSpeedMs = avgSpeed,
            avgSpeedKmh = avgSpeed * 3.6,
            steps = stepsTaken,
            cadence = cadence,
            altitudeStart = segmentStartAltitude,
            altitudeEnd = currentPressureAltitude,
            altitudeDiff = altitudeDiff,
            gradient = gradient,
            accelMagnitude = smoothedAccel.toDouble(),
            timestamp = System.currentTimeMillis()
        )

        csvManager.appendSegment(segment)
        Log.d("WalkTracker", "구간 $segmentCount 저장: ${distance}m, 경사도: ${gradient}%")

        binding.tvSegmentCount.text = "저장된 구간: ${segmentCount}개"
        binding.tvLastSegment.text = "마지막 구간: %.1fm / 경사도 %.1f%%"
            .format(distance, gradient)
    }

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            // [추가] 기압 센서 데이터 처리
            Sensor.TYPE_PRESSURE -> {
                val pressure = event.values[0]
                // 표준 기압(1013.25hPa)을 기준으로 실시간 고도(m) 계산
                currentPressureAltitude = SensorManager.getAltitude(
                    SensorManager.PRESSURE_STANDARD_ATMOSPHERE,
                    pressure
                ).toDouble()
            }

            Sensor.TYPE_LINEAR_ACCELERATION -> {
                val x = event.values[0]
                val y = event.values[1]
                val z = event.values[2]
                val magnitude = sqrt((x * x + y * y + z * z).toDouble()).toFloat()
                smoothedAccel = alpha * magnitude + (1 - alpha) * smoothedAccel
            }

            Sensor.TYPE_STEP_COUNTER -> {
                val rawSteps = event.values[0].toInt()
                if (initialStepCount == -1) {
                    initialStepCount = rawSteps
                    segmentStartStepCount = 0
                }
                currentStepCount = rawSteps - initialStepCount
                binding.tvSteps.text = "총 걸음 수: ${currentStepCount}보"
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun exportData() {
        val filePath = csvManager.getFilePath()
        Toast.makeText(context, "저장 위치:\n$filePath", Toast.LENGTH_LONG).show()
    }

    private fun updateTimerUI() {
        val h = elapsedSeconds / 3600
        val m = (elapsedSeconds % 3600) / 60
        val s = elapsedSeconds % 60
        binding.tvTimer.text = "%02d:%02d:%02d".format(h, m, s)
    }

    private fun updateLiveUI(speed: Double) {
        binding.tvSpeed.text = "현재 속도: %.2f m/s".format(speed)
        binding.tvTotalDistance.text = "총 거리: %.1f m".format(totalDistance.toDouble())
        binding.tvSegmentProgress.text = "현재 구간: %.1f / 50m".format(segmentDistance.toDouble())
        // [수정] 고도 표시도 기압 기반으로 변경
        binding.tvAltitude.text = "고도(기압): %.1f m".format(currentPressureAltitude)
    }

    private fun updateUI() {
        binding.btnStart.isEnabled = !isTracking
        binding.btnStop.isEnabled = isTracking
        binding.btnExport.isEnabled = !isTracking
        if (!isTracking) {
            binding.tvSpeed.text = "현재 속도: - m/s"
            binding.tvTotalDistance.text = "총 거리: 0 m"
            binding.tvSegmentProgress.text = "현재 구간: 0 / 50m"
            binding.tvAltitude.text = "고도: - m"
            binding.tvTimer.text = "00:00:00"
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        if (isTracking) stopTracking()
        _binding = null
    }
}