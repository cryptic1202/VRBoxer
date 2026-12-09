package com.example.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.example.R

val RussoOneFontFamily = FontFamily(
  Font(R.font.russo_one, FontWeight.Normal)
)

val ManropeFontFamily = FontFamily(
  Font(R.font.manrope, FontWeight.Normal),
  Font(R.font.manrope, FontWeight.SemiBold),
  Font(R.font.manrope, FontWeight.Bold)
)

val Typography =
  Typography(
    displayLarge = TextStyle(
      fontFamily = RussoOneFontFamily,
      fontWeight = FontWeight.Normal,
      fontSize = 36.sp,
      lineHeight = 40.sp,
      letterSpacing = 1.sp
    ),
    titleLarge = TextStyle(
      fontFamily = RussoOneFontFamily,
      fontWeight = FontWeight.Normal,
      fontSize = 22.sp,
      lineHeight = 26.sp,
      letterSpacing = 0.5.sp
    ),
    titleMedium = TextStyle(
      fontFamily = ManropeFontFamily,
      fontWeight = FontWeight.Bold,
      fontSize = 16.sp,
      lineHeight = 22.sp,
      letterSpacing = 0.25.sp
    ),
    bodyLarge = TextStyle(
      fontFamily = ManropeFontFamily,
      fontWeight = FontWeight.Normal,
      fontSize = 15.sp,
      lineHeight = 20.sp,
      letterSpacing = 0.25.sp
    ),
    labelSmall = TextStyle(
      fontFamily = ManropeFontFamily,
      fontWeight = FontWeight.SemiBold,
      fontSize = 11.sp,
      lineHeight = 14.sp,
      letterSpacing = 0.4.sp
    )
  )
