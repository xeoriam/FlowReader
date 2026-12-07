package com.flowreader.app.ui.components

import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Shared top bar for Home and Reader — back + title only (#2).
 *
 * Slimmed in v1.2 #2: 48 dp tall (was the 64 dp Material default), 40 dp
 * back button, 15 sp title — minimal chrome so it does not eat reading
 * space, in portrait and landscape alike.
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
        title = { Text(title, fontSize = 15.sp, fontWeight = FontWeight.W700) },
        modifier = modifier.height(48.dp),
        navigationIcon = {
            if (showBack) {
                IconButton(
                    onClick = { onBack?.invoke() },
                    modifier = Modifier.size(40.dp).clip(CircleShape),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        },
        colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
            containerColor = Color.Transparent,
        ),
    )
}
