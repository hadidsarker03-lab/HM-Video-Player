package com.example.videoplayer

// ওয়ালপেপারের প্রধান রঙের (০–৩৫ হিউ-বাকেট) জন্য তৈরি স্টাইল (res/values/wallpaper_tints.xml)
object WallpaperTints {
    private val styles = intArrayOf(
        R.style.WallpaperTint_0_D, R.style.WallpaperTint_0_L,
        R.style.WallpaperTint_1_D, R.style.WallpaperTint_1_L,
        R.style.WallpaperTint_2_D, R.style.WallpaperTint_2_L,
        R.style.WallpaperTint_3_D, R.style.WallpaperTint_3_L,
        R.style.WallpaperTint_4_D, R.style.WallpaperTint_4_L,
        R.style.WallpaperTint_5_D, R.style.WallpaperTint_5_L,
        R.style.WallpaperTint_6_D, R.style.WallpaperTint_6_L,
        R.style.WallpaperTint_7_D, R.style.WallpaperTint_7_L,
        R.style.WallpaperTint_8_D, R.style.WallpaperTint_8_L,
        R.style.WallpaperTint_9_D, R.style.WallpaperTint_9_L,
        R.style.WallpaperTint_10_D, R.style.WallpaperTint_10_L,
        R.style.WallpaperTint_11_D, R.style.WallpaperTint_11_L,
        R.style.WallpaperTint_12_D, R.style.WallpaperTint_12_L,
        R.style.WallpaperTint_13_D, R.style.WallpaperTint_13_L,
        R.style.WallpaperTint_14_D, R.style.WallpaperTint_14_L,
        R.style.WallpaperTint_15_D, R.style.WallpaperTint_15_L,
        R.style.WallpaperTint_16_D, R.style.WallpaperTint_16_L,
        R.style.WallpaperTint_17_D, R.style.WallpaperTint_17_L,
        R.style.WallpaperTint_18_D, R.style.WallpaperTint_18_L,
        R.style.WallpaperTint_19_D, R.style.WallpaperTint_19_L,
        R.style.WallpaperTint_20_D, R.style.WallpaperTint_20_L,
        R.style.WallpaperTint_21_D, R.style.WallpaperTint_21_L,
        R.style.WallpaperTint_22_D, R.style.WallpaperTint_22_L,
        R.style.WallpaperTint_23_D, R.style.WallpaperTint_23_L,
        R.style.WallpaperTint_24_D, R.style.WallpaperTint_24_L,
        R.style.WallpaperTint_25_D, R.style.WallpaperTint_25_L,
        R.style.WallpaperTint_26_D, R.style.WallpaperTint_26_L,
        R.style.WallpaperTint_27_D, R.style.WallpaperTint_27_L,
        R.style.WallpaperTint_28_D, R.style.WallpaperTint_28_L,
        R.style.WallpaperTint_29_D, R.style.WallpaperTint_29_L,
        R.style.WallpaperTint_30_D, R.style.WallpaperTint_30_L,
        R.style.WallpaperTint_31_D, R.style.WallpaperTint_31_L,
        R.style.WallpaperTint_32_D, R.style.WallpaperTint_32_L,
        R.style.WallpaperTint_33_D, R.style.WallpaperTint_33_L,
        R.style.WallpaperTint_34_D, R.style.WallpaperTint_34_L,
        R.style.WallpaperTint_35_D, R.style.WallpaperTint_35_L
    )

    fun style(hueBucket: Int, light: Boolean): Int =
        styles[(hueBucket.coerceIn(0, 35)) * 2 + (if (light) 1 else 0)]
}
