package com.silverpass.mobile.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.silverpass.core.sync.Place
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot

private const val NAVER_MAP_PACKAGE = "com.nhn.android.nmap"

internal fun openNaverRoute(context: Context, origin: Place, destination: Place, path: List<Pair<Double, Double>>) {
    val route = Uri.Builder()
        .scheme("nmap").authority("route").appendPath("car")
        .appendQueryParameter("slat", origin.lat.toString())
        .appendQueryParameter("slng", origin.lon.toString())
        .appendQueryParameter("sname", origin.label)
        .appendQueryParameter("dlat", destination.lat.toString())
        .appendQueryParameter("dlng", destination.lon.toString())
        .appendQueryParameter("dname", destination.label)
        .appendQueryParameter("appname", context.packageName)
    representativeWaypoints(path).forEachIndexed { index, (lat, lon) ->
        val waypoint = "v${index + 1}"
        route.appendQueryParameter("${waypoint}lat", lat.toString())
        route.appendQueryParameter("${waypoint}lng", lon.toString())
    }
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, route.build()).setPackage(NAVER_MAP_PACKAGE))
    } catch (_: ActivityNotFoundException) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$NAVER_MAP_PACKAGE")))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, "자세한 경로를 보려면 네이버지도 앱을 설치해 주세요.", Toast.LENGTH_LONG).show()
        }
    }
}

/** 네이버지도는 경로선 대신 경유점을 받으므로 실제 경로 위의 대표 지점을 전달한다. */
internal fun representativeWaypoints(path: List<Pair<Double, Double>>): List<Pair<Double, Double>> {
    if (path.size < 3) return emptyList()
    val km = DoubleArray(path.size)
    for (i in 1..path.lastIndex) {
        val (lat1, lon1) = path[i - 1]
        val (lat2, lon2) = path[i]
        val lonScale = cos(Math.toRadians((lat1 + lat2) / 2))
        km[i] = km[i - 1] + hypot(lat2 - lat1, (lon2 - lon1) * lonScale) * 111.2
    }
    val total = km.last()
    if (total < 1.5) return emptyList()
    val interior = (1 until path.lastIndex).filter { km[it] in 0.5..(total - 0.5) }
    val count = (total / 35).toInt().coerceIn(1, 5)
    return (1..count).mapNotNull { index ->
        val target = total * index / (count + 1)
        interior.minByOrNull { abs(km[it] - target) }
    }.distinct().map(path::get)
}
