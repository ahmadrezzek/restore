package com.ispmanager.app.data

/**
 * The 20 finished visual skins an account can choose between for its hotspot
 * pages. Each has its own distinct palette; layouts repeat (there are only
 * three families) but no two skins share an identical palette.
 */
val HOTSPOT_SKINS: List<HotspotSkin> = listOf(
    HotspotSkin(1, "ليلي أزرق", SkinPalette("#0b1320", "#121b2b", "#4f8cff", "#e8edf5", "#8793a6"), SkinLayout.CENTERED_CARD),
    HotspotSkin(2, "شروق", SkinPalette("#fff7ed", "#ffffff", "#ea580c", "#1c1917", "#78716c"), SkinLayout.FULL_BLEED_BANNER),
    HotspotSkin(3, "أخضر زمردي", SkinPalette("#f0fdf4", "#ffffff", "#059669", "#14532d", "#4b6358"), SkinLayout.SPLIT_PANEL),
    HotspotSkin(4, "توتي", SkinPalette("#fff1f2", "#ffffff", "#e11d48", "#3f1522", "#8a6670"), SkinLayout.CENTERED_CARD),
    HotspotSkin(5, "بنفسجي ملكي", SkinPalette("#1a1025", "#241633", "#a855f7", "#f3e8ff", "#9b8aa8"), SkinLayout.FULL_BLEED_BANNER),
    HotspotSkin(6, "رملي دافئ", SkinPalette("#f5f0e6", "#ffffff", "#b45309", "#2b2013", "#8a7b63"), SkinLayout.SPLIT_PANEL),
    HotspotSkin(7, "أزرق سماوي", SkinPalette("#eff8ff", "#ffffff", "#0284c7", "#0c2533", "#5a7483"), SkinLayout.CENTERED_CARD),
    HotspotSkin(8, "قرمزي ليلي", SkinPalette("#1a0e0e", "#261515", "#f05252", "#f6e8e8", "#a98a8a"), SkinLayout.FULL_BLEED_BANNER),
    HotspotSkin(9, "فضي أنيق", SkinPalette("#f4f4f5", "#ffffff", "#52525b", "#18181b", "#8d8d94"), SkinLayout.SPLIT_PANEL),
    HotspotSkin(10, "ذهبي فاخر", SkinPalette("#1c1708", "#2a2310", "#eab308", "#f6eecb", "#a99c6e"), SkinLayout.CENTERED_CARD),
    HotspotSkin(11, "نعناعي", SkinPalette("#ecfdf5", "#ffffff", "#10b981", "#064e3b", "#5f8d7f"), SkinLayout.FULL_BLEED_BANNER),
    HotspotSkin(12, "سماء غروب", SkinPalette("#2a1136", "#3a1a4a", "#fb7185", "#fde8ec", "#b68fa8"), SkinLayout.SPLIT_PANEL),
    HotspotSkin(13, "أزرق داكن كلاسيكي", SkinPalette("#0f1b2d", "#17273e", "#38bdf8", "#e6f2fb", "#7e93a8"), SkinLayout.CENTERED_CARD),
    HotspotSkin(14, "برتقالي حيوي", SkinPalette("#fff4ed", "#ffffff", "#fb6514", "#2c1608", "#8a6b5a"), SkinLayout.FULL_BLEED_BANNER),
    HotspotSkin(15, "أبيض ونبيتي", SkinPalette("#fafafa", "#ffffff", "#9f1239", "#1f1113", "#7d6468"), SkinLayout.SPLIT_PANEL),
    HotspotSkin(16, "تركوازي", SkinPalette("#ecfeff", "#ffffff", "#0891b2", "#083344", "#567a84"), SkinLayout.CENTERED_CARD),
    HotspotSkin(17, "رمادي فحمي", SkinPalette("#111113", "#1c1c1f", "#8b5cf6", "#ece9f5", "#8c8a94"), SkinLayout.FULL_BLEED_BANNER),
    HotspotSkin(18, "أخضر زيتي", SkinPalette("#f6f7ee", "#ffffff", "#4d7c0f", "#243008", "#71805c"), SkinLayout.SPLIT_PANEL),
    HotspotSkin(19, "وردي فاتح", SkinPalette("#fdf2f8", "#ffffff", "#db2777", "#3c0a24", "#946a84"), SkinLayout.CENTERED_CARD),
    HotspotSkin(20, "كحلي عصري", SkinPalette("#0a1628", "#0f2037", "#22d3ee", "#e3f6fb", "#6f8aa0"), SkinLayout.SPLIT_PANEL)
)
