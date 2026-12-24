package com.lockin.studyguard.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.NorthEast
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.lockin.studyguard.data.ALL_OTHER_APPS_TOKEN
import com.lockin.studyguard.data.InstalledAppInfo
import com.lockin.studyguard.ui.theme.LocalLockInPalette

@Composable
fun BentoCard(
    modifier: Modifier = Modifier,
    containerColor: Color = LocalLockInPalette.current.card,
    cornerRadius: Dp = 26.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = LocalLockInPalette.current
    val shape = RoundedCornerShape(cornerRadius)
    Surface(
        modifier = modifier
            .clip(shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        color = containerColor,
        shape = shape,
        border = BorderStroke(1.dp, palette.border),
        shadowElevation = if (containerColor == palette.card && !palette.isDark) 1.dp else 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            content = content,
        )
    }
}

@Composable
fun CircleArrowBadge(
    size: Dp = 36.dp,
    iconSize: Dp = 16.dp,
) {
    val palette = LocalLockInPalette.current
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(palette.circleBtn),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.NorthEast,
            contentDescription = null,
            tint = palette.ink,
            modifier = Modifier.size(iconSize),
        )
    }
}

@Composable
fun StatusDotPill(
    text: String,
    dotColor: Color,
    backgroundColor: Color = LocalLockInPalette.current.circleBtn,
    textColor: Color = LocalLockInPalette.current.ink,
) {
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(backgroundColor)
            .padding(horizontal = 11.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(dotColor),
        )
        Text(
            text = text,
            color = textColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun PillBadge(
    text: String,
    backgroundColor: Color,
    textColor: Color = LocalLockInPalette.current.ink,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(backgroundColor)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = textColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
            maxLines = 1,
        )
    }
}

@Composable
fun KpiPastelTile(
    title: String,
    value: String,
    backgroundColor: Color,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLockInPalette.current
    BentoCard(
        modifier = modifier.heightIn(min = 104.dp),
        containerColor = backgroundColor,
        cornerRadius = 24.dp,
        onClick = onClick,
    ) {
        Text(
            text = title,
            color = palette.ink.copy(alpha = 0.72f),
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom,
        ) {
            Text(
                text = value,
                color = palette.ink,
                fontSize = 24.sp,
                fontWeight = FontWeight.ExtraBold,
                style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                maxLines = 1,
            )
            if (onClick != null) {
                CircleArrowBadge(size = 30.dp, iconSize = 14.dp)
            }
        }
    }
}

/**
 * Tablet-friendly searchable installed-app picker dialog.
 * Supports single-select (Trigger Study App / Strict Lock) or multi-select (Apps to Block + "All Other Apps").
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppPickerDialog(
    title: String,
    subtitle: String,
    apps: List<InstalledAppInfo>,
    multiSelect: Boolean,
    includeAllOtherAppsOption: Boolean = false,
    initialSelected: Set<String> = emptySet(),
    onDismiss: () -> Unit,
    onConfirm: (List<InstalledAppInfo>, Boolean) -> Unit,
) {
    val palette = LocalLockInPalette.current
    var query by remember { mutableStateOf("") }
    var selectedPkgs by remember { mutableStateOf(initialSelected - ALL_OTHER_APPS_TOKEN) }
    var allOtherSelected by remember { mutableStateOf(initialSelected.contains(ALL_OTHER_APPS_TOKEN)) }

    val filtered = remember(apps, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) apps
        else apps.filter {
            it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 620.dp),
            shape = RoundedCornerShape(28.dp),
            color = palette.card,
            border = BorderStroke(1.dp, palette.border),
            shadowElevation = 16.dp,
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(title, color = palette.ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text(subtitle, color = palette.muted, fontSize = 12.sp)
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close", tint = palette.muted)
                    }
                }

                Spacer(Modifier.height(12.dp))

                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Search installed apps...", fontSize = 13.sp, color = palette.muted) },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = palette.muted) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Rounded.Close, contentDescription = "Clear", tint = palette.muted)
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(18.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = palette.shell,
                        unfocusedContainerColor = palette.shell,
                        focusedBorderColor = palette.ink.copy(alpha = 0.4f),
                        unfocusedBorderColor = palette.border,
                        focusedTextColor = palette.ink,
                        unfocusedTextColor = palette.ink,
                    ),
                )

                if (multiSelect && (selectedPkgs.isNotEmpty() || allOtherSelected)) {
                    Spacer(Modifier.height(10.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (allOtherSelected) {
                            PillBadge(
                                text = "All Other Apps ✓",
                                backgroundColor = palette.blush,
                                textColor = palette.ink,
                            )
                        }
                        selectedPkgs.take(6).forEach { pkg ->
                            val lbl = apps.firstOrNull { it.packageName == pkg }?.label ?: pkg
                            PillBadge(
                                text = lbl,
                                backgroundColor = palette.mint,
                                textColor = palette.ink,
                            )
                        }
                        if (selectedPkgs.size > 6) {
                            PillBadge(
                                text = "+${selectedPkgs.size - 6} more",
                                backgroundColor = palette.shell,
                                textColor = palette.muted,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (includeAllOtherAppsOption && multiSelect) {
                        item(key = "wildcard_all") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(if (allOtherSelected) palette.blush else palette.shell)
                                    .border(1.dp, palette.border, RoundedCornerShape(16.dp))
                                    .clickable { allOtherSelected = !allOtherSelected }
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.Rounded.Shield,
                                    contentDescription = null,
                                    tint = palette.ink,
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        ALL_OTHER_APPS_TOKEN,
                                        color = palette.ink,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                    )
                                    Text(
                                        "Block every other distracting app automatically",
                                        color = palette.muted,
                                        fontSize = 11.sp,
                                    )
                                }
                                Checkbox(checked = allOtherSelected, onCheckedChange = { allOtherSelected = it })
                            }
                        }
                    }

                    items(filtered, key = { it.packageName }) { app ->
                        val checked = selectedPkgs.contains(app.packageName)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (checked) palette.mint.copy(alpha = 0.7f) else palette.shell)
                                .clickable {
                                    if (!multiSelect) {
                                        onConfirm(listOf(app), false)
                                    } else {
                                        selectedPkgs = if (checked) selectedPkgs - app.packageName
                                        else selectedPkgs + app.packageName
                                    }
                                }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(palette.card),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = app.label.take(1).uppercase(),
                                    color = palette.ink,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 14.sp,
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = app.label,
                                    color = palette.ink,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = app.packageName,
                                    color = palette.muted,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (multiSelect) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = {
                                        selectedPkgs = if (checked) selectedPkgs - app.packageName
                                        else selectedPkgs + app.packageName
                                    },
                                )
                            } else if (checked) {
                                Icon(Icons.Rounded.Check, contentDescription = null, tint = palette.ink)
                            }
                        }
                    }
                }

                if (multiSelect) {
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        Button(
                            onClick = {
                                val chosen = apps.filter { selectedPkgs.contains(it.packageName) }
                                onConfirm(chosen, allOtherSelected)
                            },
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.ink,
                                contentColor = palette.inkInv,
                            ),
                        ) {
                            Text(
                                text = "Done (${selectedPkgs.size + if (allOtherSelected) 1 else 0})",
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
        }
    }
}
