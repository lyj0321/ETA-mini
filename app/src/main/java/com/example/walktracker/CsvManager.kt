package com.example.walktracker

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.*

class CsvManager(private val context: Context) {

    private val dateFormat = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault())
    private val sessionId = dateFormat.format(Date())

    // [수정 핵심] 권한 문제가 없는 앱 전용 외부 저장소 경로 사용
    // 경로: /sdcard/Android/data/com.example.walktracker/files/WalkData/session_...csv
    private val outputDir: File by lazy {
        val dir = File(context.getExternalFilesDir(null), "WalkData")
        if (!dir.exists()) dir.mkdirs()
        dir
    }

    private val csvFile: File by lazy {
        File(outputDir, "session_${sessionId}.csv")
    }

    // AI 학습용 컬럼 (Pandas에서 읽기 편하도록 영어 소문자 통일)
    private val header = listOf(
        "segment_id", "distance_m", "duration_sec", "avg_speed_ms",
        "avg_speed_kmh", "steps", "cadence_spm", "altitude_start_m",
        "altitude_end_m", "altitude_diff_m", "gradient_pct",
        "accel_magnitude", "timestamp_ms"
    ).joinToString(",")

    init {
        try {
            if (!csvFile.exists()) {
                FileWriter(csvFile, true).use { it.write(header + "\n") }
            }
        } catch (e: Exception) {
            Log.e("CsvManager", "파일 생성 실패: ${e.message}")
        }
    }

    fun appendSegment(data: SegmentData) {
        try {
            // 소수점 4자리까지 유지 (AI 학습용 정밀도 확보)
            val row = listOf(
                data.segmentId,
                "%.2f".format(data.distance),
                "%.2f".format(data.durationSec),
                "%.4f".format(data.avgSpeedMs),
                "%.4f".format(data.avgSpeedKmh),
                data.steps,
                "%.2f".format(data.cadence),
                "%.2f".format(data.altitudeStart),
                "%.2f".format(data.altitudeEnd),
                "%.2f".format(data.altitudeDiff),
                "%.4f".format(data.gradient), // 경사도는 미세한 차이가 중요함
                "%.4f".format(data.accelMagnitude),
                data.timestamp
            ).joinToString(",")

            FileWriter(csvFile, true).use { it.write(row + "\n") }
            Log.d("CsvManager", "구간 ${data.segmentId} 저장 완료")
        } catch (e: Exception) {
            Log.e("CsvManager", "데이터 기록 실패: ${e.message}")
        }
    }

    fun getFilePath(): String = csvFile.absolutePath

    fun getAllSessions(): List<File> {
        return outputDir.listFiles { f -> f.extension == "csv" }?.toList() ?: emptyList()
    }
}