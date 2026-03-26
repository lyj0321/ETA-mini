package com.example.walktracker

data class SegmentData(
    val segmentId: Int,           // 구간 번호
    val distance: Double,         // 구간 거리 (m)
    val durationSec: Double,      // 소요 시간 (초)
    val avgSpeedMs: Double,       // 평균 속도 (m/s)
    val avgSpeedKmh: Double,      // 평균 속도 (km/h)
    val steps: Int,               // 구간 내 걸음 수
    val cadence: Double,          // 케이던스 (보/분)
    val altitudeStart: Double,    // 구간 시작 고도 (m)
    val altitudeEnd: Double,      // 구간 종료 고도 (m)
    val altitudeDiff: Double,     // 고도 변화 (+상승 / -하강)
    val gradient: Double,         // 경사도 (%)
    val accelMagnitude: Double,   // 평균 가속도 크기 (m/s²)
    val timestamp: Long           // 기록 시각 (Unix ms)
)
