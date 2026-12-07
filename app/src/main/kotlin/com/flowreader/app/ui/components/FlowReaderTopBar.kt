package com.flowreader.app.ui.components

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Shared top bar for Home and Reader — back + title only (#2).
 *
 * All reader controls live in the bottom dock (ReaderScreen.ReaderDock);
 * this bar deliberately carries no action buttons. The old Fullscreen /
 * Settings buttons were no-op placeholders that only showed a toast, so
 * they are removed rather than moved.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FlowReaderTopBar(
    title: String,
    showBack: Boolean = false,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    CenterAlignedTopAppBar(
        title = { Text(title) },
        modifier = modifier,
        navigationIcon = {
            if (showBack) {
                IconButton(
                    onClick = { onBack?.invoke() },
                    modifier = Modifier.size(48.dp).clip(CircleShape),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                    )
                }
            }
        },
        colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
            containerColor = Color.Transparent,
        ),
    )
}
