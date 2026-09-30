package com.decouvertes.decoviews.ui.theme

import androidx.compose.ui.graphics.Color

// Decouvertes brand palette (sampled from logo/)
val BrandYellow = Color(0xFFFED74F)
val BrandOrange = Color(0xFFFF751D)
val BrandBlack = Color(0xFF0B0B0C)

// Base surfaces (neutral blacks, matching the logo's black)
val HudBackground = BrandBlack
val HudSurface = Color(0xFF161618)
val HudSurfaceVariant = Color(0xFF222225)
val HudOutline = Color(0xFF34343A)

// Glass overlays drawn on top of the video feed
val HudGlass = BrandBlack.copy(alpha = 0.55f)
val HudGlassStrong = BrandBlack.copy(alpha = 0.78f)
val HudGlassBorder = Color.White.copy(alpha = 0.12f)

// Text
val HudText = Color(0xFFF5F5F4)
val HudTextMuted = Color(0xFFA3A3A8)

// Semantic accents
val HudAccent = BrandYellow         // primary / selected / call to action
val HudWarn = BrandOrange           // caution / flight mode / reticle
// Safety states keep conventional colors so they are never confused with branding
val HudOk = Color(0xFF3DDC84)       // healthy / link ok
val HudDanger = Color(0xFFFF4D4F)   // armed / recording / critical
val HudLight = BrandYellow
