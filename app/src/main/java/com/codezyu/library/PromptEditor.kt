package com.codezyu.library

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
internal fun PromptEditor(initial: PromptKind, dismiss: () -> Unit) {
    val store = Ctx.current.prompts
    var page by remember { mutableStateOf(initial) }
    var draft by remember { mutableStateOf(store.value) }
    Dialog(
        onDismissRequest = dismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            Modifier.windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(14.dp)
                .widthIn(max = 560.dp)
                .fillMaxWidth(),
            color = Paper,
            shape = RoundedCornerShape(18.dp),
        ) {
            Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "编辑提示词",
                        Modifier.weight(1f),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    TextButton(onClick = dismiss) { Text("取消") }
                    Button(
                        onClick = {
                            store.save(draft)
                            dismiss()
                        },
                        shape = RoundedCornerShape(9.dp),
                        contentPadding = PaddingValues(horizontal = 15.dp, vertical = 8.dp),
                    ) {
                        Text("保存")
                    }
                }
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    Text("所有书共用，下次提问或总结时生效。", color = Muted, fontSize = 13.sp)
                    for (row in PromptKind.entries.chunked(3)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            for (kind in row) {
                                val selected = page == kind
                                Surface(
                                    selected = selected,
                                    onClick = { page = kind },
                                    modifier = Modifier.weight(1f),
                                    color =
                                        if (selected) MaterialTheme.colorScheme.secondaryContainer
                                        else Buff,
                                    contentColor = if (selected) Accent else Ink,
                                    shape = RoundedCornerShape(8.dp),
                                ) {
                                    Box(
                                        Modifier.heightIn(min = 40.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            kind.label,
                                            fontSize = 13.sp,
                                            fontWeight =
                                                if (selected) FontWeight.SemiBold
                                                else FontWeight.Normal,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    key(page) {
                        OutlinedTextField(
                            value = draft[page],
                            onValueChange = { draft = draft.edited(page, it) },
                            label = { Text(page.label) },
                            minLines = 5,
                            maxLines = 10,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            textStyle =
                                MaterialTheme.typography.bodyLarge.copy(
                                    fontSize = 15.sp,
                                    lineHeight = 23.sp,
                                ),
                        )
                        Text(page.hint, color = Muted, fontSize = 13.sp, lineHeight = 20.sp)
                    }
                }
            }
        }
    }
}
