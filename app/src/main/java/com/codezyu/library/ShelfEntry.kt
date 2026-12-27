package com.codezyu.library

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import org.json.JSONObject

// Use the saved locator, not the screen page number of a reflowable book.
internal fun readingLocation(b: Book, position: String): String {
    if (position.isBlank()) return ""
    if (b.pdf) return position.toIntOrNull()?.let { "第 ${it+1} 页" }.orEmpty()
    return runCatching { JSONObject(position).optString("title").trim() }
        .getOrDefault("")
        .takeUnless { it == "null" || it == b.title }
        .orEmpty()
}

@Composable
private fun BookMore(b: Book, selected: Boolean, small: Boolean = false) {
    val nav = Nav.current
    if (selected)
        Icon(Icons.Outlined.CheckCircle, "已选择", Modifier.padding(8.dp).size(21.dp), tint = Accent)
    else
        IconButton(
            onClick = { nav.menu = b },
            modifier = if (small) Modifier.size(36.dp) else Modifier.size(44.dp),
        ) {
            Icon(Icons.Outlined.MoreHoriz, "更多操作", Modifier.size(21.dp), tint = Muted)
        }
}

@Composable
internal fun ShelfEntry(
    b: Book,
    resume: Boolean,
    grid: Boolean,
    selected: Boolean,
    modifier: Modifier,
) {
    val app = Ctx.current
    val location = remember(b) { readingLocation(b, app.get("position:${b.id}")) }
    val normalTitle = if (resume) 21.sp else 17.sp
    val progress = if (b.progress >= 100) "已读" else if (b.opened > 0) "${b.progress}%" else "未读"
    val marked =
        if (selected)
            modifier.background(
                MaterialTheme.colorScheme.secondaryContainer,
                RoundedCornerShape(9.dp),
            )
        else modifier
    if (grid) {
        Column(marked.padding(top = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Cover(b, 112)
            Spacer(Modifier.height(9.dp))
            Text(
                b.title,
                Modifier.fillMaxWidth(),
                fontSize = 15.sp,
                lineHeight = 21.sp,
                fontWeight = FontWeight.SemiBold,
                minLines = 2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    progress,
                    Modifier.weight(1f),
                    fontSize = 12.sp,
                    color = if (b.opened > 0) Accent else Muted,
                )
                BookMore(b, selected, true)
            }
            if (b.opened > 0) ProgressRule(b.progress, Modifier.fillMaxWidth())
        }
        return
    }
    val meta =
        listOf(b.author, b.ext.uppercase(), b.category)
            .filter(String::isNotBlank)
            .joinToString("  ·  ")
    val row =
        if (resume)
            marked
                .padding(top = 14.dp, bottom = 4.dp)
                .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(15.dp))
                .padding(start = 15.dp, end = 8.dp, top = 10.dp, bottom = 13.dp)
        else marked.padding(vertical = 14.dp)
    Row(row, verticalAlignment = Alignment.CenterVertically) {
        Cover(b, if (resume) 76 else 50)
        Column(Modifier.padding(start = 14.dp).weight(1f)) {
            if (resume)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "继续阅读",
                        color = Accent,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                    )
                    Icon(
                        Icons.AutoMirrored.Outlined.ArrowForward,
                        null,
                        Modifier.padding(start = 5.dp).size(16.dp),
                        tint = Accent,
                    )
                    Spacer(Modifier.weight(1f))
                    BookMore(b, selected, true)
                }
            Text(
                b.title,
                Modifier.padding(end = 4.dp),
                fontWeight = FontWeight.SemiBold,
                fontFamily = if (resume) FontFamily.Serif else FontFamily.Default,
                fontSize = normalTitle,
                lineHeight = if (resume) 27.sp else 23.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                meta,
                Modifier.padding(top = 3.dp, end = 3.dp),
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (b.opened > 0) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 5.dp, end = if (resume) 7.dp else 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        location.ifBlank { b.status },
                        Modifier.weight(1f),
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = Accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (progress != b.status || location.isNotBlank())
                        Text(
                            progress,
                            fontSize = 13.sp,
                            color = Accent,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(start = 7.dp),
                        )
                }
                if (resume)
                    ProgressRule(
                        b.progress,
                        Modifier.fillMaxWidth().padding(top = 6.dp, end = 7.dp),
                    )
            } else
                Text(
                    "未读",
                    Modifier.padding(top = 3.dp),
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = Muted,
                )
        }
        if (!resume) BookMore(b, selected)
    }
    if (!resume) HorizontalDivider(Modifier.padding(start = 64.dp))
}
