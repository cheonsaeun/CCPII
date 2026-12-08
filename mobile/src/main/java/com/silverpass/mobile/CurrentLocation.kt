package com.silverpass.mobile

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.resume

internal object CurrentLocation {
    private val roadAndNumber = Regex("""(?:^|\s)[^\s,]+(?:대로|로|길)(?:\s+\d+[가-힣]*길)?\s+\d+(?:-\d+)?(?=\s|,|$)""")

    val permissions = arrayOf(
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION,
    )

    fun hasPermission(context: Context): Boolean = permissions.any { isGranted(context, it) }

    private fun isGranted(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    suspend fun get(context: Context, manager: LocationManager): Location? {
        if (!hasPermission(context)) return null
        val enabled = manager.getProviders(true)
        val providers = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
            if (isGranted(context, Manifest.permission.ACCESS_FINE_LOCATION)) add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
        }.filter { it in enabled }

        return withTimeoutOrNull(15_000L) {
            for (provider in providers) {
                val result = withTimeoutOrNull(8_000L) {
                    suspendCancellableCoroutine { continuation ->
                        val signal = CancellationSignal()
                        continuation.invokeOnCancellation { signal.cancel() }
                        LocationManagerCompat.getCurrentLocation(
                            manager, provider, signal, ContextCompat.getMainExecutor(context),
                        ) { value -> continuation.resume(value) }
                    }
                }
                if (result != null) return@withTimeoutOrNull result
            }
            null
        }
    }

    suspend fun roadAddress(context: Context, location: Location): String? {
        if (!Geocoder.isPresent()) return null
        val geocoder = Geocoder(context, Locale.KOREA)
        val addresses = withTimeoutOrNull(6_000L) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                suspendCancellableCoroutine { continuation ->
                    geocoder.getFromLocation(location.latitude, location.longitude, 3, object : Geocoder.GeocodeListener {
                        override fun onGeocode(addresses: MutableList<Address>) = continuation.resume(addresses)
                        override fun onError(errorMessage: String?) = continuation.resume(emptyList())
                    })
                }
            } else {
                withContext(Dispatchers.IO) {
                    try {
                        @Suppress("DEPRECATION")
                        geocoder.getFromLocation(location.latitude, location.longitude, 3).orEmpty()
                    } catch (_: IOException) {
                        emptyList()
                    }
                }
            }
        }.orEmpty()
        return addresses.firstNotNullOfOrNull { address ->
            val line = address.getAddressLine(0)?.removePrefix("대한민국 ")?.trim()
            line?.takeIf(roadAndNumber::containsMatchIn) ?: listOfNotNull(
                address.adminArea, address.locality, address.subAdminArea, address.subLocality,
                address.thoroughfare, address.subThoroughfare,
            ).distinct().joinToString(" ").takeIf(roadAndNumber::containsMatchIn)
        }
    }
}
