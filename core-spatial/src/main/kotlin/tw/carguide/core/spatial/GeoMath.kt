package tw.carguide.core.spatial

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure spherical & local planar geodesic helpers for Taiwan road spatial matching.
 */
object GeoMath {
    private const val EARTH_RADIUS_METERS = 6_371_000.0
    private const val METERS_PER_DEG_LAT = 111_320.0

    fun haversineMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val rLat1 = Math.toRadians(lat1)
        val rLat2 = Math.toRadians(lat2)
        val a = sin(dLat / 2.0).pow(2) + cos(rLat1) * cos(rLat2) * sin(dLng / 2.0).pow(2)
        val c = 2.0 * atan2(sqrt(a), sqrt((1.0 - a).coerceAtLeast(0.0)))
        return EARTH_RADIUS_METERS * c
    }

    fun minimumBearingDiffDeg(a: Float, b: Float): Double {
        val normA = ((a % 360f) + 360f) % 360f
        val normB = ((b % 360f) + 360f) % 360f
        val diff = abs(normA - normB).toDouble()
        return if (diff > 180.0) 360.0 - diff else diff
    }

    /**
     * Equirectangular projection point-to-segment distance in meters (sub-centimeter accurate < 2km).
     */
    fun pointToSegmentDistanceMeters(
        lat: Double,
        lng: Double,
        startLat: Double,
        startLng: Double,
        endLat: Double,
        endLng: Double
    ): Double {
        val cosLat = cos(Math.toRadians(lat)).coerceAtLeast(0.1)
        val px = lng * METERS_PER_DEG_LAT * cosLat
        val py = lat * METERS_PER_DEG_LAT
        val ax = startLng * METERS_PER_DEG_LAT * cosLat
        val ay = startLat * METERS_PER_DEG_LAT
        val bx = endLng * METERS_PER_DEG_LAT * cosLat
        val by = endLat * METERS_PER_DEG_LAT

        val abx = bx - ax
        val aby = by - ay
        val abLenSq = abx * abx + aby * aby
        if (abLenSq <= 1e-6) {
            return sqrt((px - ax).pow(2) + (py - ay).pow(2))
        }
        val t = (((px - ax) * abx + (py - ay) * aby) / abLenSq).coerceIn(0.0, 1.0)
        val projX = ax + t * abx
        val projY = ay + t * aby
        return sqrt((px - projX).pow(2) + (py - projY).pow(2))
    }

    /**
     * Expands a point into (minLat, maxLat, minLng, maxLng) for spatial index lookup.
     */
    fun boundingBox(lat: Double, lng: Double, radiusMeters: Double): DoubleArray {
        val dLat = radiusMeters / METERS_PER_DEG_LAT
        val cosLat = cos(Math.toRadians(lat)).coerceAtLeast(0.1)
        val dLng = radiusMeters / (METERS_PER_DEG_LAT * cosLat)
        return doubleArrayOf(lat - dLat, lat + dLat, lng - dLng, lng + dLng)
    }

    private const val GRID_SCALE = 200.0

    /**
     * Returns all 550m spatial grid keys overlapping the bounding box (with 1-cell padding
     * to catch long segments whose midpoint lies in an adjacent cell).
     */
    fun computeGridKeysForBounds(
        minLat: Double,
        maxLat: Double,
        minLng: Double,
        maxLng: Double
    ): List<Long> {
        val latStart = kotlin.math.floor(minLat * GRID_SCALE).toLong() - 1L
        val latEnd = kotlin.math.floor(maxLat * GRID_SCALE).toLong() + 1L
        val lngStart = kotlin.math.floor(minLng * GRID_SCALE).toLong() - 1L
        val lngEnd = kotlin.math.floor(maxLng * GRID_SCALE).toLong() + 1L
        val keys = ArrayList<Long>()
        for (latCell in latStart..latEnd) {
            for (lngCell in lngStart..lngEnd) {
                keys.add((latCell shl 20) or (lngCell and 0xFFFFFL))
            }
        }
        return keys
    }
}
