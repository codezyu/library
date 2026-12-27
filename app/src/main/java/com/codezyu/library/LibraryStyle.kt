package com.codezyu.library

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.core.graphics.drawable.toBitmap

val Ink
    @Composable get() = MaterialTheme.colorScheme.onSurface
val Accent
    @Composable get() = MaterialTheme.colorScheme.primary
val Muted
    @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
val Paper
    @Composable get() = MaterialTheme.colorScheme.surface
val Buff
    @Composable get() = MaterialTheme.colorScheme.surfaceVariant
val Vermilion = Color(0xffe84e27)

private val Day =
    lightColorScheme(
        primary = Color(0xffa63b1f),
        onPrimary = Color.White,
        primaryContainer = Color(0xfff3eee2),
        onPrimaryContainer = Color(0xff302820),
        secondary = Color(0xff49564e),
        secondaryContainer = Color(0xfff8e6da),
        onSecondaryContainer = Color(0xff75351b),
        background = Color(0xfffbfaf6),
        surface = Color(0xfffbfaf6),
        surfaceVariant = Color(0xfff0efe8),
        surfaceContainerLowest = Color.White,
        surfaceContainerLow = Color(0xfff9f8f3),
        surfaceContainer = Color(0xfff6f5ef),
        surfaceContainerHigh = Color(0xfffbfaf6),
        surfaceContainerHighest = Color(0xfff0efe8),
        surfaceTint = Color.Transparent,
        onSurface = Color(0xff1c2925),
        onBackground = Color(0xff1c2925),
        onSurfaceVariant = Color(0xff5d6762),
        outline = Color(0xff848e87),
        outlineVariant = Color(0xffe2e4dc),
    )
private val Night =
    darkColorScheme(
        primary = Color(0xffffae8b),
        onPrimary = Color(0xff45200e),
        primaryContainer = Color(0xff31302b),
        onPrimaryContainer = Color(0xfff0ece2),
        secondary = Color(0xffb1cebf),
        secondaryContainer = Color(0xff513629),
        onSecondaryContainer = Color(0xffffdcc7),
        background = Color(0xff202120),
        surface = Color(0xff202120),
        surfaceVariant = Color(0xff2d302f),
        surfaceContainerLow = Color(0xff232625),
        surfaceContainer = Color(0xff272a29),
        surfaceContainerHigh = Color(0xff272a29),
        surfaceContainerHighest = Color(0xff363a38),
        surfaceTint = Color.Transparent,
        onSurface = Color(0xffe4e6dc),
        onBackground = Color(0xffe4e6dc),
        onSurfaceVariant = Color(0xffb7bfb9),
        outline = Color(0xff87958c),
        outlineVariant = Color(0xff414843),
    )

@Composable
fun LibraryTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (dark) Night else Day,
        shapes =
            Shapes(
                small = RoundedCornerShape(10.dp),
                medium = RoundedCornerShape(14.dp),
                large = RoundedCornerShape(18.dp),
            ),
        content = content,
    )
}

@Composable
fun LibraryMark(size: Dp) {
    val app = Ctx.current
    val icon =
        remember(app) {
            app.packageManager
                .getApplicationIcon(app.packageName)
                .toBitmap(216, 216)
                .asImageBitmap()
        }
    Image(icon, null, Modifier.size(size))
}

@Composable
fun MainNavigation(nav: LibraryNav) {
    val titles = listOf("找书", "书架", "我的")
    Row(Modifier.fillMaxWidth().selectableGroup()) {
        listOf(Icons.Outlined.Search, Icons.Outlined.AutoStories, Icons.Outlined.PersonOutline)
            .forEachIndexed { i, ic ->
                val selected = i == nav.tab
                val color = if (selected) Accent else Muted
                Column(
                    Modifier.weight(1f)
                        .selectable(selected, role = Role.Tab, onClick = { nav.tab = i })
                        .heightIn(min = 64.dp)
                        .padding(bottom = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier.width(28.dp)
                            .height(3.dp)
                            .background(
                                if (selected) Vermilion else Color.Transparent,
                                RoundedCornerShape(bottomStart = 2.dp, bottomEnd = 2.dp),
                            )
                    )
                    Spacer(Modifier.height(8.dp))
                    Icon(ic, null, Modifier.size(23.dp), tint = color)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        titles[i],
                        color = color,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    )
                }
            }
    }
}

@Composable
fun LibraryTabs(
    labels: List<String>,
    selected: Int,
    modifier: Modifier = Modifier,
    select: (Int) -> Unit,
) {
    val scroll = rememberScrollState()
    Row(
        modifier.selectableGroup().horizontalScroll(scroll),
        horizontalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        labels.forEachIndexed { i, label ->
            val active = i == selected
            Column(
                Modifier.selectable(active, role = Role.Tab, onClick = { select(i) }),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.heightIn(min = 44.dp), contentAlignment = Alignment.Center) {
                    Text(
                        label,
                        color = if (active) Accent else Muted,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                        fontSize = 15.sp,
                    )
                }
                Box(
                    Modifier.size(22.dp, 3.dp)
                        .background(
                            if (active) Accent else Color.Transparent,
                            RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp),
                        )
                )
            }
        }
    }
}

@Composable
fun SectionTitle(title: String, modifier: Modifier = Modifier) {
    Text(
        title,
        modifier,
        color = Ink,
        fontWeight = FontWeight.SemiBold,
        fontSize = 17.sp,
        lineHeight = 24.sp,
    )
}

@Composable
fun BookArtwork(bitmap: Bitmap?, title: String, author: String, identity: String, width: Int) {
    val colors =
        listOf(
            Color(0xff23594e),
            Color(0xff785135),
            Color(0xff823f36),
            Color(0xff304c68),
            Color(0xff564766),
        )
    val coverColor = colors[Math.floorMod(identity.hashCode(), colors.size)]
    val shape =
        RoundedCornerShape(topStart = 2.dp, bottomStart = 2.dp, topEnd = 4.dp, bottomEnd = 4.dp)
    val large = width >= 78
    Box(
        Modifier.width(width.dp)
            .aspectRatio(.69f)
            .shadow(2.dp, shape)
            .clip(shape)
            .background(coverColor)
    ) {
        if (bitmap != null)
            Image(
                bitmap.asImageBitmap(),
                null,
                Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        else
            Column(
                Modifier.fillMaxSize()
                    .padding(
                        start = (width * .155f).dp,
                        end = (width * .09f).dp,
                        top = (width * .17f).dp,
                        bottom = (width * .14f).dp,
                    )
            ) {
                Box(Modifier.width((width * .22f).dp).height(2.dp).background(Vermilion))
                Spacer(Modifier.height((width * .09f).dp))
                Text(
                    title,
                    fontFamily = FontFamily.Serif,
                    color = Color(0xfffff8e2),
                    fontSize = if (large) 15.sp else 10.sp,
                    lineHeight = if (large) 20.sp else 13.sp,
                    maxLines = if (large) 4 else 3,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.weight(1f))
                if (large && author.isNotBlank())
                    Text(
                        author,
                        color = Color(0xffffefd1),
                        fontSize = 10.sp,
                        lineHeight = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
            }
        Canvas(Modifier.matchParentSize()) {
            val spine = size.width * .065f
            drawRect(
                Brush.horizontalGradient(
                    listOf(Color.Black.copy(.16f), Color.White.copy(.13f), Color.Transparent),
                    endX = spine,
                ),
                size = Size(spine, size.height),
            )
            drawLine(Color.Black.copy(.1f), Offset(spine, 0f), Offset(spine, size.height))
        }
    }
}

@Composable
fun ProgressRule(percent: Int, modifier: Modifier = Modifier) {
    Box(modifier.height(3.dp).clip(RoundedCornerShape(3.dp)).background(Muted.copy(.18f))) {
        Box(
            Modifier.fillMaxHeight()
                .fillMaxWidth(percent.coerceIn(0, 100) / 100f)
                .background(Accent)
        )
    }
}
