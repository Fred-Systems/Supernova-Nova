package com.supernova.launcher.features

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherWallpapersTest {

    @Test
    fun `every WMO group maps to its condition`() {
        assertEquals(WeatherWallpapers.Condition.CLEAR, WeatherWallpapers.fromWmo(0))
        assertEquals(WeatherWallpapers.Condition.PARTLY_CLOUDY, WeatherWallpapers.fromWmo(2))
        assertEquals(WeatherWallpapers.Condition.OVERCAST, WeatherWallpapers.fromWmo(3))
        assertEquals(WeatherWallpapers.Condition.FOG_MIST, WeatherWallpapers.fromWmo(48))
        assertEquals(WeatherWallpapers.Condition.DRIZZLE, WeatherWallpapers.fromWmo(53))
        assertEquals(WeatherWallpapers.Condition.SLEET_WINTRY_MIX, WeatherWallpapers.fromWmo(57))
        assertEquals(WeatherWallpapers.Condition.SLEET_WINTRY_MIX, WeatherWallpapers.fromWmo(66))
        assertEquals(WeatherWallpapers.Condition.RAIN, WeatherWallpapers.fromWmo(80))
        assertEquals(WeatherWallpapers.Condition.HEAVY_RAIN_THUNDERSTORM, WeatherWallpapers.fromWmo(82))
        assertEquals(WeatherWallpapers.Condition.HEAVY_RAIN_THUNDERSTORM, WeatherWallpapers.fromWmo(96))
        assertEquals(WeatherWallpapers.Condition.SNOW, WeatherWallpapers.fromWmo(85))
        assertEquals(WeatherWallpapers.Condition.HEAVY_SNOW_BLIZZARD, WeatherWallpapers.fromWmo(86))
        assertEquals(WeatherWallpapers.Condition.HEAVY_SNOW_BLIZZARD, WeatherWallpapers.fromWmo(75))
    }

    @Test
    fun `unknown codes are unmapped`() {
        assertNull(WeatherWallpapers.fromWmo(-1))
        assertNull(WeatherWallpapers.fromWmo(999))
    }

    @Test
    fun `sunset bucket covers windows around sunrise and sunset`() {
        // Sunrise 06:00 (360), sunset 19:30 (1170).
        assertEquals(WeatherWallpapers.Bucket.SUNSET, WeatherWallpapers.bucketAt(330, 360, 1170))
        assertEquals(WeatherWallpapers.Bucket.SUNSET, WeatherWallpapers.bucketAt(405, 360, 1170))
        assertEquals(WeatherWallpapers.Bucket.SUNSET, WeatherWallpapers.bucketAt(1125, 360, 1170))
        assertEquals(WeatherWallpapers.Bucket.SUNSET, WeatherWallpapers.bucketAt(1215, 360, 1170))
        assertEquals(WeatherWallpapers.Bucket.DAY, WeatherWallpapers.bucketAt(406, 360, 1170))
        assertEquals(WeatherWallpapers.Bucket.DAY, WeatherWallpapers.bucketAt(800, 360, 1170))
        assertEquals(WeatherWallpapers.Bucket.NIGHT, WeatherWallpapers.bucketAt(1216, 360, 1170))
        assertEquals(WeatherWallpapers.Bucket.NIGHT, WeatherWallpapers.bucketAt(314, 360, 1170))
        assertEquals(WeatherWallpapers.Bucket.NIGHT, WeatherWallpapers.bucketAt(0, 360, 1170))
    }

    @Test
    fun `clock fallback buckets when sun times are unknown`() {
        assertEquals(WeatherWallpapers.Bucket.SUNSET, WeatherWallpapers.bucketAt(6 * 60 + 30, null, null))
        assertEquals(WeatherWallpapers.Bucket.SUNSET, WeatherWallpapers.bucketAt(18 * 60 + 15, null, null))
        assertEquals(WeatherWallpapers.Bucket.DAY, WeatherWallpapers.bucketAt(12 * 60, null, null))
        assertEquals(WeatherWallpapers.Bucket.NIGHT, WeatherWallpapers.bucketAt(2 * 60, null, null))
    }

    @Test
    fun `all 33 files exist in the catalogue in day sunset night order`() {
        assertEquals(33, WeatherWallpapers.ALL_FILES.size)
        assertEquals(33, WeatherWallpapers.ALL_FILES.toSet().size)
        assertEquals(
            listOf("clear_day.webp", "clear_sunset.webp", "clear_night.webp"),
            WeatherWallpapers.ALL_FILES.take(3)
        )
        assertTrue(WeatherWallpapers.ALL_FILES.contains("heavy_snow_blizzard_night.webp"))
        assertTrue(WeatherWallpapers.ALL_FILES.contains("sleet_wintry_mix_sunset.webp"))
    }

    @Test
    fun `labels read condition and time`() {
        assertEquals("Rain — Night", WeatherWallpapers.labelOf("rain_night.webp"))
        assertEquals(
            "Heavy snow / blizzard — Day",
            WeatherWallpapers.labelOf("heavy_snow_blizzard_day.webp")
        )
    }

    // BuiltInWallpapers' catalogue (27 drawn + 33 weather + 24 photos) is
    // exercised on-device: its drawn entries parse Android colors, which
    // JVM unit tests cannot. The weather file list above is the source the
    // Weather section is built from.
}
