package com.silverpass.mobile.ui

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.tan

/** 네이버 정적 지도 위에 경로를 지도와 같은 배율로 투영한다. */
internal data class RouteCardViewport(val latCell: Int, val lonCell: Int, val zoom: Int, val width: Int) {
    private val centerY = mercatorY(latCell / 100.0)
    private val worldPixels = worldPixelsAt(zoom)

    fun position(lat: Double, lon: Double): Pair<Double, Double> {
        val x = (lon - lonCell / 100.0) / 360 * worldPixels
        val y = (mercatorY(lat) - centerY) * worldPixels
        return (0.5 + x / width) to (0.5 + y / (width / 3))
    }

    companion object {
        fun fit(path: List<Pair<Double, Double>>): RouteCardViewport? {
            if (path.size < 2) return null
            val minLat = path.minOf { it.first }
            val maxLat = path.maxOf { it.first }
            val minLon = path.minOf { it.second }
            val maxLon = path.maxOf { it.second }
            // 서버에는 0.01도 격자로 반올림한 지도 중심만 전달한다.
            val latCell = ((minLat + maxLat) * 50).roundToInt()
            val lonCell = ((minLon + maxLon) * 50).roundToInt()
            val centerY = mercatorY(latCell / 100.0)
            val centerLon = lonCell / 100.0
            val dx = maxOf(abs(minLon - centerLon), abs(maxLon - centerLon)) / 360
            val dy = maxOf(abs(mercatorY(minLat) - centerY), abs(mercatorY(maxLat) - centerY))

            // 줌 레벨 사이의 차이를 이미지 크기로 맞춰 경로의 상하 여백을 줄인다.
            for (zoom in 16 downTo 4) {
                val world = worldPixelsAt(zoom)
                val height = ceil(maxOf(dx * world / (0.45 * 3), dy * world / 0.40)).toInt().coerceAtLeast(128)
                if (height <= 256) return RouteCardViewport(latCell, lonCell, zoom, width = height * 3)
            }
            return null
        }

        // 공개 좌표의 기준 마커로 확인한 네이버 이미지의 픽셀 배율.
        private fun worldPixelsAt(zoom: Int) = (512 shl zoom).toDouble()

        private fun mercatorY(latitude: Double): Double =
            -ln(tan(PI / 4 + Math.toRadians(latitude) / 2)) / (2 * PI)
    }
}
