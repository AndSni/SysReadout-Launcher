package com.asnidev.sysreadout.ui

import android.text.format.DateFormat
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.asnidev.sysreadout.LauncherViewModel
import com.asnidev.sysreadout.Screen
import com.asnidev.sysreadout.apps.AppEntry
import com.asnidev.sysreadout.data.AppKey
import com.asnidev.sysreadout.data.EntryStyle
import com.asnidev.sysreadout.data.HAlign
import com.asnidev.sysreadout.data.HomePages
import com.asnidev.sysreadout.data.LauncherPrefs
import com.asnidev.sysreadout.data.StyleElement
import com.asnidev.sysreadout.data.VAlign
import com.asnidev.sysreadout.system.LockService
import com.asnidev.sysreadout.system.SystemActions
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import java.util.Date
import kotlin.math.abs

private val EntryGap = 6.dp
private val SwipeThreshold = 72.dp

private enum class Swipe { UP, DOWN, LEFT, RIGHT }

@Composable
fun HomeScreen(vm: LauncherViewModel, haze: HazeState) {
    val context = LocalContext.current
    val styled = LocalStyled.current
    val prefs by vm.prefs.collectAsState()
    val apps by vm.apps.collectAsState()
    val safe by vm.safeMode.collectAsState()
    val byKey = remember(apps) { apps.associateBy { it.key } }
    val pages = HomePages.shownCount(prefs, safe)

    val horizontal = when (prefs.hAlign) {
        HAlign.START -> Alignment.Start
        HAlign.CENTER -> Alignment.CenterHorizontally
        HAlign.END -> Alignment.End
    }

    val currentPrefs by rememberUpdatedState(prefs)
    val onSwipe: (Swipe) -> Unit = { dir ->
        when (dir) {
            Swipe.UP -> vm.screen = Screen.DRAWER
            Swipe.DOWN -> SystemActions.expandNotifications(context)
            Swipe.LEFT -> vm.perform(currentPrefs.swipeLeft)
                ?.let { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
            Swipe.RIGHT -> vm.perform(currentPrefs.swipeRight)
                ?.let { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
        }
    }

    val taps = Modifier.pointerInput(Unit) {
        detectTapGestures(
            onLongPress = { vm.screen = Screen.SETTINGS },
            onDoubleTap = {
                if (currentPrefs.doubleTapLock && !LockService.lock()) {
                    Toast.makeText(context, "enable the lock service in accessibility settings", Toast.LENGTH_SHORT).show()
                    SystemActions.openAccessibilitySettings(context)
                }
            },
        )
    }

    if (HomePages.swipeActionsActive(pages)) {
        Column(
            Modifier
                .fillMaxSize()
                .then(taps)
                .pointerInput(Unit) {
                    var total = Offset.Zero
                    val threshold = SwipeThreshold.toPx()
                    detectDragGestures(
                        onDragStart = { total = Offset.Zero },
                        onDragEnd = {
                            val (dx, dy) = total
                            when {
                                abs(dy) > abs(dx) && dy < -threshold -> onSwipe(Swipe.UP)
                                abs(dy) > abs(dx) && dy > threshold -> onSwipe(Swipe.DOWN)
                                abs(dx) > abs(dy) && dx < -threshold -> onSwipe(Swipe.LEFT)
                                abs(dx) > abs(dy) && dx > threshold -> onSwipe(Swipe.RIGHT)
                            }
                        },
                    ) { change, amount ->
                        change.consume()
                        total += amount
                    }
                }
                .safePadding(prefs.topGapDp.dp)
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = horizontal,
        ) {
            if (safe) SafeModeNote(prefs.entryStyle, haze, styled, onResume = vm::leaveSafeMode)
            HomeGroup(vm, prefs, byKey, 0, 1, horizontal, haze, styled, Modifier.weight(1f).fillMaxWidth())
        }
    } else {
        // Left and right belong to the pager, so only vertical swipes are detected here.
        // No safe mode note: safe mode has one page.
        Box(
            Modifier
                .fillMaxSize()
                .then(taps)
                .pointerInput(Unit) {
                    var total = 0f
                    val threshold = SwipeThreshold.toPx()
                    detectVerticalDragGestures(
                        onDragStart = { total = 0f },
                        onDragEnd = {
                            if (total < -threshold) onSwipe(Swipe.UP) else if (total > threshold) onSwipe(Swipe.DOWN)
                        },
                    ) { change, amount ->
                        change.consume()
                        total += amount
                    }
                }
                .safePadding(prefs.topGapDp.dp),
        ) {
            val loop = prefs.loopPages
            key(pages, loop) {
                // Not saveable: the view model holds the page.
                val pager = remember {
                    PagerState(HomePages.pagerPage(vm.currentPage, pages, loop)) { if (loop) Int.MAX_VALUE else pages }
                }
                LaunchedEffect(pager) {
                    snapshotFlow { pager.currentPage }.collect { vm.currentPage = HomePages.pageIndex(it, pages) }
                }
                LaunchedEffect(pager) {
                    snapshotFlow { vm.firstPageRequests }.drop(1).collect {
                        pager.scrollToPage(HomePages.firstPagerPage(pager.currentPage, pages, loop))
                    }
                }
                HorizontalPager(pager, Modifier.fillMaxSize()) { at ->
                    HomeGroup(
                        vm, prefs, byKey, HomePages.pageIndex(at, pages), pages, horizontal, haze, styled,
                        Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 16.dp),
                    )
                }
            }
        }
    }
}

/**
 * Clock, date and menu of one page. They move as one group, placed by "vertical position":
 * at the default (center) the clock stays clear of the banner and log table at the top.
 */
@Composable
private fun HomeGroup(
    vm: LauncherViewModel,
    prefs: LauncherPrefs,
    byKey: Map<AppKey, AppEntry>,
    page: Int,
    pages: Int,
    horizontal: Alignment.Horizontal,
    haze: HazeState,
    styled: Styled,
    modifier: Modifier,
) {
    val entries = HomePages.listOf(prefs, page).mapNotNull { byKey[it] }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val rowHeight = remember(measurer, density, styled) {
        with(density) { measurer.measure("Ag", styled.menu).size.height.toDp() } + EntryPadV * 2 + EntryGap
    }

    Column(
        modifier,
        verticalArrangement = when (prefs.vAlign) {
            VAlign.TOP -> Arrangement.Top
            VAlign.CENTER -> Arrangement.Center
            VAlign.BOTTOM -> Arrangement.Bottom
        },
        horizontalAlignment = horizontal,
    ) {
        // Height of the clock block and the space under it, worked out from the text so that
        // a page without it knows the room on a page with it, and the other way round.
        val clockHeight = with(density) {
            val clock = if (prefs.showClock) measurer.measure("0", styled.clock).size.height.toDp() else 0.dp
            val date = if (prefs.showDate) {
                measurer.measure("0", styled.date).size.height.toDp() + 4.dp + EntryPadV * 2
            } else 0.dp
            if (prefs.showClock || prefs.showDate) clock + date + 16.dp else 0.dp
        }
        val clockHere = HomePages.showsClock(page, pages, prefs.clockPage)

        if (clockHere && (prefs.showClock || prefs.showDate)) {
            ClockBlock(prefs.showClock, prefs.showDate, horizontal, prefs.entryStyle, haze, styled)
            Spacer(Modifier.height(16.dp))
        }

        // fill = false: the menu is only as tall as its entries, so the group can be centered;
        // its maximum is still the free space left by the clock, which caps the entries.
        BoxWithConstraints(Modifier.weight(1f, fill = false).fillMaxWidth()) {
            val capacity = ((maxHeight + EntryGap) / rowHeight).toInt().coerceAtLeast(1)
            val other = if (clockHere) maxHeight + clockHeight else maxHeight - clockHeight
            val otherCapacity = ((other + EntryGap) / rowHeight).toInt().coerceAtLeast(1)
            LaunchedEffect(capacity, otherCapacity, clockHere) {
                vm.menuCapacity = if (clockHere) capacity else otherCapacity
                vm.menuCapacityNoClock = if (clockHere) otherCapacity else capacity
            }

            // Entries come first: the indicator shows only if there is room left under them,
            // so turning pages on never pushes a pinned app off the screen.
            val rows = when {
                entries.isNotEmpty() -> minOf(entries.size, capacity)
                prefs.showHint -> 2 // the hint wraps to two lines
                else -> 0
            }
            val indicatorHeight = IndicatorGap + EntryPadV * 2 +
                with(density) { measurer.measure("[1/1]", styled.date).size.height.toDp() }
            val showIndicator = pages > 1 && prefs.pageIndicator &&
                (rowHeight * rows - EntryGap).coerceAtLeast(0.dp) + indicatorHeight <= maxHeight

            Column(horizontalAlignment = horizontal, modifier = Modifier.fillMaxWidth()) {
                Column(
                    Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(EntryGap),
                    horizontalAlignment = horizontal,
                ) {
                    if (entries.isEmpty() && prefs.showHint) {
                        val ink = styled.date.color
                        Text(
                            styled.text(StyleElement.DATE, "swipe up for apps · long-press one to pin it"),
                            style = styled.date,
                            color = styled.ink(prefs.entryStyle, ink),
                            modifier = Modifier
                                .backing(prefs.entryStyle, haze, styled, ink)
                                .padding(horizontal = EntryPadH, vertical = EntryPadV),
                        )
                    }
                    entries.take(capacity).forEachIndexed { i, entry -> HomeEntry(vm, entry, i, page, pages, haze, styled) }
                }
                if (showIndicator) PageIndicator(page, pages, prefs.entryStyle, haze, styled)
            }
        }
    }
}

private val IndicatorGap = 16.dp

@Composable
private fun PageIndicator(page: Int, pages: Int, style: EntryStyle, haze: HazeState, styled: Styled) {
    val ink = styled.date.color
    Text(
        "[${page + 1}/$pages]",
        style = styled.date,
        color = styled.ink(style, ink),
        modifier = Modifier
            .padding(top = IndicatorGap)
            .backing(style, haze, styled, ink)
            .clearAndSetSemantics { contentDescription = "page ${page + 1} of $pages" }
            .padding(horizontal = EntryPadH, vertical = EntryPadV),
    )
}

@Composable
private fun HomeEntry(
    vm: LauncherViewModel,
    entry: AppEntry,
    index: Int,
    page: Int,
    pages: Int,
    haze: HazeState,
    styled: Styled,
) {
    val context = LocalContext.current
    val prefs by vm.prefs.collectAsState()
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }

    Box {
        EntryChip(
            text = styled.prefix(index) + styled.text(StyleElement.MENU, vm.label(entry)),
            style = prefs.entryStyle,
            haze = haze,
            styled = styled,
            onClick = {
                if (!vm.launch(entry.key)) Toast.makeText(context, "can't open ${entry.label}", Toast.LENGTH_SHORT).show()
            },
            onLongClick = { menu = true },
        )
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            MenuItem("rename") { menu = false; renaming = true }
            MenuItem("move up") { menu = false; vm.move(entry.key, page, -1) }
            MenuItem("move down") { menu = false; vm.move(entry.key, page, 1) }
            if (pages > 1) {
                val taken = HomePages.pagesOf(prefs, entry.key)
                (0 until pages).filter { it !in taken }.forEach { to ->
                    MenuItem("move to page ${to + 1}") {
                        menu = false
                        if (!vm.moveToPage(entry.key, page, to)) {
                            Toast.makeText(context, "no vertical space left on home", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
            MenuItem(if (pages > 1) "remove from this page" else "remove from home") { menu = false; vm.unpin(entry.key, page) }
            MenuItem("app info") { menu = false; vm.repo.openInfo(entry.key) }
        }
    }
    if (renaming) {
        RenameDialog(entry.label, vm.label(entry), onDismiss = { renaming = false }) {
            vm.rename(entry.key, it)
            renaming = false
        }
    }
}

@Composable
private fun ClockBlock(
    showClock: Boolean,
    showDate: Boolean,
    align: Alignment.Horizontal,
    style: EntryStyle,
    haze: HazeState,
    styled: Styled,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }

    // Restarted on every return to the foreground, so the clock is never stale after sleep.
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = System.currentTimeMillis()
                delay(60_000 - now % 60_000)
            }
        }
    }

    val quiet = remember { MutableInteractionSource() }
    Column(horizontalAlignment = align) {
        if (showClock) {
            val pattern = if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm"
            Text(
                styled.text(StyleElement.CLOCK, DateFormat.format(pattern, Date(now)).toString()),
                style = styled.clock,
                color = styled.ink(style, styled.clock.color),
                modifier = Modifier
                    .backing(style, haze, styled, styled.clock.color)
                    .clickable(quiet, null) { SystemActions.openAlarms(context) }
                    .padding(horizontal = EntryPadH),
            )
        }
        if (showDate) {
            Text(
                styled.text(StyleElement.DATE, DateFormat.format("EEE d MMM", Date(now)).toString()),
                style = styled.date,
                color = styled.ink(style, styled.date.color),
                modifier = Modifier
                    .padding(top = 4.dp)
                    .backing(style, haze, styled, styled.date.color)
                    .clickable(quiet, null) { SystemActions.openCalendar(context) }
                    .padding(horizontal = EntryPadH, vertical = EntryPadV),
            )
        }
    }
}

/** Shown in safe mode: what happened and the one tap that undoes it. */
@Composable
private fun SafeModeNote(style: EntryStyle, haze: HazeState, styled: Styled, onResume: () -> Unit) {
    val ink = styled.date.color
    Text(
        styled.text(StyleElement.DATE, "safe mode after repeated crashes · tap to resume"),
        style = styled.date,
        color = styled.ink(style, ink),
        modifier = Modifier
            .padding(bottom = 12.dp)
            .backing(style, haze, styled, ink)
            .clickable(onClick = onResume)
            .padding(horizontal = EntryPadH, vertical = EntryPadV),
    )
}

@Composable
fun MenuItem(text: String, onClick: () -> Unit) =
    DropdownMenuItem(text = { Text(text, style = Type.row) }, onClick = onClick)
