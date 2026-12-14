package com.asnidev.sysreadout.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.composed
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Keeps content clear of the system bars and the camera cutout. With the status bar hidden
 * the bars no longer reserve the top edge, so the cutout is added: the larger of the two
 * wins on each side, and nothing changes while the status bar is shown. [extraTop] is the
 * user's own gap below that (settings › appearance › top gap).
 */
fun Modifier.safePadding(extraTop: Dp = 0.dp): Modifier = composed {
    windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout)).padding(top = extraTop)
}
