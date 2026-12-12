package com.oxied.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object OxiedColors {
    val CanvasBg = Color(0xFF07080C)
    val Surface1 = Color(0xFF10131C)
    val Surface2 = Color(0xFF171B26)
    val SurfaceElevated = Color(0xFF1D2230)
    val BorderHairline = Color(0xFF232838)
    val BorderGlow = Color(0x66FF5226)
    val BorderCyan = Color(0x6638BDF8)
    val EmberCore = Color(0xFFFF4D24)
    val EmberGlow = Color(0xFFFF9040)
    val Titanium = Color(0xFFE2E8F0)
    val CyanPulse = Color(0xFF38BDF8)
    val EmeraldOk = Color(0xFF10B981)
    val AmberWarn = Color(0xFFF59E0B)
    val GoldRoot = Color(0xFFFBBF24)
    val DangerRed = Color(0xFFEF4444)
    val TextHigh = Color(0xFFF8FAFC)
    val TextMid = Color(0xFF94A3B8)
    val TextLow = Color(0xFF64748B)
}

@Composable
fun OxiedBrandMark(
    modifier: Modifier = Modifier,
    active: Boolean = false
) {
    val glowAlpha by animateFloatAsState(
        targetValue = if (active) 1f else 0.35f,
        animationSpec = tween(durationMillis = 400),
        label = "brand_mark_glow"
    )

    Canvas(modifier = modifier) {
        val minDim = size.minDimension
        val strokeWidth = (minDim * 0.14f).coerceAtLeast(2f)
        val inset = strokeWidth / 2f + minDim * 0.04f
        val arcSize = Size(
            width = (size.width - inset * 2f).coerceAtLeast(1f),
            height = (size.height - inset * 2f).coerceAtLeast(1f)
        )
        val topLeft = Offset(inset, inset)

        // Signature Ember split-arc (158f..290f)
        drawArc(
            brush = Brush.linearGradient(
                colors = listOf(OxiedColors.EmberCore, OxiedColors.EmberGlow),
                start = Offset(0f, size.height),
                end = Offset(size.width, 0f)
            ),
            startAngle = 158f,
            sweepAngle = 132f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
        )

        // Signature Titanium split-arc (338f..110f)
        drawArc(
            color = OxiedColors.Titanium.copy(alpha = if (active) 0.95f else 0.68f),
            startAngle = 338f,
            sweepAngle = 132f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
        )

        // Glowing center dot
        val center = Offset(size.width / 2f, size.height / 2f)
        if (active) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        OxiedColors.EmberCore.copy(alpha = 0.55f * glowAlpha),
                        Color.Transparent
                    ),
                    center = center,
                    radius = minDim * 0.34f
                ),
                radius = minDim * 0.34f,
                center = center
            )
        }
        drawCircle(
            color = if (active) OxiedColors.EmberGlow else OxiedColors.Titanium.copy(alpha = 0.55f),
            radius = minDim * 0.12f,
            center = center
        )
    }
}

@Composable
fun OxiedTopBar(
    vpnRunning: Boolean,
    shizukuReady: Boolean,
    rootGranted: Boolean = false
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(OxiedColors.CanvasBg.copy(alpha = 0.96f))
            .statusBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OxiedBrandMark(
                    modifier = Modifier.size(28.dp),
                    active = vpnRunning
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = "Oxied",
                        color = OxiedColors.TextHigh,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = (-0.3).sp,
                        maxLines = 1
                    )
                    Text(
                        text = "RUST SECURITY ENGINE",
                        color = OxiedColors.TextLow,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.1.sp,
                        maxLines = 1
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val shieldColor = if (vpnRunning) OxiedColors.EmeraldOk else OxiedColors.AmberWarn
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(shieldColor.copy(alpha = 0.14f))
                        .border(1.dp, shieldColor.copy(alpha = 0.35f), RoundedCornerShape(50))
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(shieldColor)
                    )
                    Text(
                        text = "SHIELD",
                        color = shieldColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false
                    )
                }

                val (privilegeLabel, privilegeColor) = when {
                    rootGranted -> "ROOT" to OxiedColors.GoldRoot
                    shizukuReady -> "SHIZUKU" to OxiedColors.CyanPulse
                    else -> "NON-ROOT" to OxiedColors.TextLow
                }
                OxiedPillBadge(
                    text = privilegeLabel,
                    color = privilegeColor
                )
            }
        }
        HorizontalDivider(thickness = 1.dp, color = OxiedColors.BorderHairline)
    }
}

private data class NavTabItem(
    val index: Int,
    val label: String,
    val icon: ImageVector
)

private val OxiedNavTabs = listOf(
    NavTabItem(0, "Shield", Icons.Rounded.Shield),
    NavTabItem(1, "Bersih", Icons.Rounded.CleaningServices),
    NavTabItem(2, "App", Icons.Rounded.Apps),
    NavTabItem(3, "Game", Icons.Rounded.SportsEsports),
    NavTabItem(4, "Kernel", Icons.Rounded.Memory)
)

@Composable
fun OxiedFloatingNavBar(
    selectedTab: Int,
    onSelectTab: (Int) -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(26.dp),
            color = OxiedColors.Surface1,
            border = BorderStroke(1.dp, OxiedColors.BorderHairline),
            shadowElevation = 12.dp
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(6.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OxiedNavTabs.forEach { tab ->
                    val isSelected = selectedTab == tab.index
                    val contentColor by animateColorAsState(
                        targetValue = if (isSelected) OxiedColors.TextHigh else OxiedColors.TextMid,
                        animationSpec = tween(220),
                        label = "nav_content_color"
                    )
                    val iconTint by animateColorAsState(
                        targetValue = if (isSelected) OxiedColors.EmberGlow else OxiedColors.TextMid,
                        animationSpec = tween(220),
                        label = "nav_icon_tint"
                    )

                    val pillShape = RoundedCornerShape(20.dp)
                    val itemModifier = Modifier
                        .weight(1f)
                        .clip(pillShape)
                        .then(
                            if (isSelected) {
                                Modifier
                                    .background(
                                        brush = Brush.horizontalGradient(
                                            colors = listOf(
                                                OxiedColors.EmberCore.copy(alpha = 0.28f),
                                                OxiedColors.EmberGlow.copy(alpha = 0.14f)
                                            )
                                        ),
                                        shape = pillShape
                                    )
                                    .border(1.dp, OxiedColors.BorderGlow, pillShape)
                            } else {
                                Modifier
                            }
                        )
                        .clickable { onSelectTab(tab.index) }
                        .padding(vertical = 8.dp, horizontal = 2.dp)

                    Column(
                        modifier = itemModifier,
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = tab.icon,
                            contentDescription = tab.label,
                            tint = iconTint,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = tab.label,
                            color = contentColor,
                            fontSize = 10.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun OxiedHeroOrb(
    vpnRunning: Boolean,
    blockedCount: Long,
    healthLabel: String,
    onToggle: () -> Unit
) {
    val infiniteTransition = rememberInfiniteTransition(label = "hero_orb_transition")
    val orbitAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 12000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "hero_orb_rotation"
    )
    val pulseGlow by infiniteTransition.animateFloat(
        initialValue = 0.45f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "hero_orb_pulse"
    )

    OxiedCard(
        modifier = Modifier.fillMaxWidth(),
        highlighted = vpnRunning,
        highlightBorder = OxiedColors.BorderGlow,
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 22.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(176.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onToggle),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.size(176.dp)) {
                    val minDim = size.minDimension
                    val center = Offset(size.width / 2f, size.height / 2f)

                    if (vpnRunning) {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    OxiedColors.EmberCore.copy(alpha = 0.22f * pulseGlow),
                                    OxiedColors.EmberGlow.copy(alpha = 0.06f * pulseGlow),
                                    Color.Transparent
                                ),
                                center = center,
                                radius = minDim * 0.5f
                            ),
                            radius = minDim * 0.5f,
                            center = center
                        )
                    }

                    // Subtle outer radar hairline ring
                    drawCircle(
                        color = OxiedColors.BorderHairline,
                        radius = minDim * 0.46f,
                        center = center,
                        style = Stroke(width = 1.5.dp.toPx())
                    )

                    val arcStroke = 6.dp.toPx()
                    val inset = minDim * 0.10f
                    val arcSize = Size(minDim - inset * 2f, minDim - inset * 2f)
                    val topLeft = Offset(inset, inset)

                    rotate(
                        degrees = if (vpnRunning) orbitAngle else 0f,
                        pivot = center
                    ) {
                        // Primary split arc
                        drawArc(
                            brush = if (vpnRunning) {
                                Brush.linearGradient(
                                    colors = listOf(OxiedColors.EmberCore, OxiedColors.EmberGlow)
                                )
                            } else {
                                SolidColor(OxiedColors.TextLow.copy(alpha = 0.35f))
                            },
                            startAngle = 200f,
                            sweepAngle = 128f,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = arcStroke, cap = StrokeCap.Round)
                        )

                        // Secondary split arc
                        drawArc(
                            brush = if (vpnRunning) {
                                Brush.linearGradient(
                                    colors = listOf(
                                        OxiedColors.CyanPulse.copy(alpha = 0.85f),
                                        OxiedColors.Titanium.copy(alpha = 0.9f)
                                    )
                                )
                            } else {
                                SolidColor(OxiedColors.BorderHairline)
                            },
                            startAngle = 20f,
                            sweepAngle = 128f,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = arcStroke, cap = StrokeCap.Round)
                        )
                    }
                }

                // Inner tap target core
                Box(
                    modifier = Modifier
                        .size(104.dp)
                        .clip(CircleShape)
                        .background(
                            brush = Brush.verticalGradient(
                                colors = if (vpnRunning) {
                                    listOf(OxiedColors.SurfaceElevated, OxiedColors.Surface1)
                                } else {
                                    listOf(OxiedColors.Surface2, OxiedColors.Surface1)
                                }
                            )
                        )
                        .border(
                            width = 1.5.dp,
                            color = if (vpnRunning) OxiedColors.BorderGlow else OxiedColors.BorderHairline,
                            shape = CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (vpnRunning) Icons.Rounded.Shield else Icons.Rounded.PowerSettingsNew,
                        contentDescription = if (vpnRunning) "Matikan Proteksi" else "Aktifkan Proteksi",
                        tint = if (vpnRunning) OxiedColors.EmberGlow else OxiedColors.TextMid,
                        modifier = Modifier.size(38.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = if (vpnRunning) "PROTEKSI AKTIF" else "KETUK UNTUK AKTIFKAN",
                color = if (vpnRunning) OxiedColors.EmeraldOk else OxiedColors.TextMid,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.2.sp
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = "$blockedCount",
                color = OxiedColors.TextHigh,
                fontSize = 36.sp,
                fontWeight = FontWeight.ExtraBold,
                style = TextStyle(fontFeatureSettings = "tnum")
            )

            Text(
                text = "permintaan iklan & pelacak diblokir",
                color = OxiedColors.TextMid,
                fontSize = 12.sp,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(12.dp))

            val isHealthy = healthLabel.contains("3/3") ||
                healthLabel.contains("optimal", ignoreCase = true)
            OxiedPillBadge(
                text = healthLabel,
                color = if (isHealthy) OxiedColors.EmeraldOk else OxiedColors.AmberWarn
            )
        }
    }
}

@Composable
fun OxiedRadialGaugeTile(
    title: String,
    valueText: String,
    subText: String,
    fraction: Float,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    val clamped = fraction.coerceIn(0f, 1f)
    val animatedFraction by animateFloatAsState(
        targetValue = clamped,
        animationSpec = tween(durationMillis = 550, easing = FastOutSlowInEasing),
        label = "radial_gauge_fraction"
    )
    val pct = (clamped * 100f).toInt()

    OxiedCard(
        modifier = modifier,
        contentPadding = PaddingValues(14.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier.size(54.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.size(54.dp)) {
                    val strokePx = 5.5.dp.toPx()
                    val inset = strokePx / 2f
                    val arcSize = Size(size.width - strokePx, size.height - strokePx)
                    val topLeft = Offset(inset, inset)

                    // 240° track
                    drawArc(
                        color = OxiedColors.SurfaceElevated,
                        startAngle = 150f,
                        sweepAngle = 240f,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = strokePx, cap = StrokeCap.Round)
                    )

                    // 240° value arc
                    if (animatedFraction > 0.005f) {
                        drawArc(
                            color = accentColor,
                            startAngle = 150f,
                            sweepAngle = 240f * animatedFraction,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = strokePx, cap = StrokeCap.Round)
                        )
                    }
                }

                Text(
                    text = "$pct%",
                    color = OxiedColors.TextHigh,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    maxLines = 1
                )
            }

            Text(
                text = title,
                color = OxiedColors.TextMid,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        Text(
            text = valueText,
            color = OxiedColors.TextHigh,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            style = TextStyle(fontFeatureSettings = "tnum"),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(modifier = Modifier.height(2.dp))

        Text(
            text = subText,
            color = OxiedColors.TextLow,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun OxiedCard(
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    highlightBorder: Color = OxiedColors.BorderGlow,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(22.dp)
    val borderColor = if (highlighted) highlightBorder else OxiedColors.BorderHairline

    Box(
        modifier = modifier
            .clip(shape)
            .background(
                brush = Brush.verticalGradient(
                    colors = listOf(Color(0xFF121622), Color(0xFF0C0E16))
                ),
                shape = shape
            )
            .border(width = 1.dp, color = borderColor, shape = shape)
    ) {
        Column(
            modifier = Modifier.padding(contentPadding),
            content = content
        )
    }
}

@Composable
fun OxiedSegmentedTabs(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val outerShape = RoundedCornerShape(16.dp)
    val innerShape = RoundedCornerShape(12.dp)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(outerShape)
            .background(OxiedColors.Surface2)
            .border(1.dp, OxiedColors.BorderHairline, outerShape)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        options.forEachIndexed { index, label ->
            val isSelected = index == selectedIndex
            val textColor by animateColorAsState(
                targetValue = if (isSelected) OxiedColors.TextHigh else OxiedColors.TextMid,
                animationSpec = tween(200),
                label = "segmented_tab_text"
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(innerShape)
                    .then(
                        if (isSelected) {
                            Modifier
                                .background(OxiedColors.EmberCore.copy(alpha = 0.2f), innerShape)
                                .border(1.dp, OxiedColors.BorderGlow, innerShape)
                        } else {
                            Modifier
                        }
                    )
                    .clickable { onSelect(index) }
                    .padding(vertical = 9.dp, horizontal = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    color = textColor,
                    fontSize = 12.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
fun OxiedSearchBar(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(shape)
            .background(OxiedColors.Surface2)
            .border(1.dp, OxiedColors.BorderHairline, shape)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Rounded.Search,
            contentDescription = "Cari",
            tint = OxiedColors.TextLow,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterStart
        ) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    color = OxiedColors.TextLow,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(
                    color = OxiedColors.TextHigh,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Normal
                ),
                cursorBrush = SolidColor(OxiedColors.EmberCore),
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (value.isNotEmpty()) {
            Spacer(modifier = Modifier.width(6.dp))
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "Hapus pencarian",
                tint = OxiedColors.TextMid,
                modifier = Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .clickable { onValueChange("") }
            )
        }
    }
}

@Composable
fun OxiedPillBadge(
    text: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(50)
    Box(
        modifier = modifier
            .clip(shape)
            .background(color.copy(alpha = 0.14f))
            .border(1.dp, color.copy(alpha = 0.35f), shape)
            .padding(horizontal = 9.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = color,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}
