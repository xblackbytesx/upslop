// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.ui.post

import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.xblackbytesx.upslop.ui.theme.Up

/** What you can do with your own comment (decision 35). */
class OwnComment(val onEdit: () -> Unit, val onDelete: () -> Unit)

/** The "More" button on your own comment: Edit and Delete. */
@Composable
fun OwnMenu(own: OwnComment) {
    var open by remember { mutableStateOf(false) }
    Box {
        ActionIcon(Icons.Rounded.MoreVert, "More", Up.palette.inkMuted, compact = true) { open = true }
        DropdownMenu(open, onDismissRequest = { open = false }, containerColor = Up.palette.raised) {
            DropdownMenuItem(text = { Text("Edit", color = Up.palette.ink) }, onClick = {
                open = false
                own.onEdit()
            })
            DropdownMenuItem(text = { Text("Delete", color = Up.palette.ink) }, onClick = {
                open = false
                own.onDelete()
            })
        }
    }
}

/** Asked before a comment is deleted: Reddit has no undo. */
@Composable
fun ConfirmDelete(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Up.palette.raised,
        title = { Text("Delete this comment?") },
        text = { Text("It's removed from Reddit for everyone. If it has replies, they stay under \"[deleted]\". This can't be undone.") },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Delete") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
