package dev.musaed.app.ui.chat

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowLeft
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.musaed.app.data.SettledStep
import dev.musaed.app.data.TurnProgress
import dev.musaed.app.ui.titleForDisplay
import kotlinx.coroutines.delay

/**
 * What the turn is doing, in one line, and what it did, in one line.
 *
 * The shape is the approved design and it is fixed: a row of 56 dp that never wraps, never grows
 * and never moves. While the turn runs it carries three pulsing dots, the present-tense label, the
 * seconds so far and a chevron; when the turn settles the dots and the seconds go, the label turns
 * past tense, and the row stays exactly where it was so nothing jumps under the reader's eye.
 *
 * Nothing here invents a step. Every row is a step the turn really took, and a turn that took none
 * shows no rows at all: the one line still says how long it thought, because that happened, but
 * there is nothing to open.
 *
 * The failure case is the one the owner cares about most: a failed step is never silent. Its row
 * stays in place, says why in the accent colour on a second line inside the same block, and offers
 * the way back. It does not become a dialog, a toast, or a line that says everything went well.
 */

/** The live row: three pulsing dots, the label, the seconds so far, the chevron. */
@Composable
internal fun ThinkingRow(
    progress: TurnProgress,
    modifier: Modifier = Modifier
) {
    val label = progress.runningStep?.title?.takeIf { it.isNotBlank() } ?: "بيفكّر"
    val seconds = rememberElapsedSeconds(
        startedAt = progress.startedAt,
        endedAt = 0L,
        running = progress.running
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(ROW_HEIGHT)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PulseDots()
        Spacer(Modifier.width(10.dp))
        Text(
            text = label,
            style = LABEL_STYLE,
            color = BODY,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(8.dp))
        SecondsSlot(seconds)
        Spacer(Modifier.width(6.dp))
        Icon(
            imageVector = Icons.Outlined.KeyboardArrowLeft,
            contentDescription = null,
            tint = MUTED,
            modifier = Modifier.size(18.dp)
        )
    }
}

/**
 * The settled row: one line, and the steps behind it when it is opened.
 *
 * [steps] and [seconds] come from the message, not from the live progress: the transcript is what
 * survives a reload, a scroll and the next turn, and a collapse that dies on any of those is not a
 * collapse. A failed step opens the block by itself, because a calm line over a turn that produced
 * nothing is the exact dishonesty this panel exists to stop.
 */
@Composable
internal fun SettledThinkingRow(
    steps: List<SettledStep>,
    seconds: Int,
    modifier: Modifier = Modifier
) {
    val failed = steps.any { it.status == FAILED.name }
    // Opened by the reader, or forced open by a failure. A failure is never folded away.
    var opened by remember(steps.size, failed) { mutableStateOf(failed) }
    val shown = steps.filter { it.title.isNotBlank() }
    val line = thinkingLine(seconds)
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(ROW_HEIGHT)
                .padding(horizontal = 4.dp)
                .clickable(enabled = shown.isNotEmpty()) { opened = !opened },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = line,
                style = LABEL_STYLE,
                color = if (failed) BODY else SECONDARY,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            Icon(
                imageVector = if (opened) Icons.Outlined.KeyboardArrowDown
                else Icons.Outlined.KeyboardArrowLeft,
                contentDescription = if (opened) "اقفل" else "افتح",
                tint = MUTED,
                modifier = Modifier.size(18.dp)
            )
        }
        if (opened && shown.isNotEmpty()) {
            StepCard(steps = shown)
        }
    }
}

/** The raised card the line opens into: one row per step, each row openable on its own. */
@Composable
private fun StepCard(steps: List<SettledStep>) {
    var openStep by remember { mutableStateOf<String?>(null) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp)
            .background(CARD, RoundedCornerShape(16.dp))
            .padding(vertical = 2.dp)
    ) {
        Column {
            steps.forEachIndexed { index, step ->
                if (index > 0) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp)
                            .height(1.dp)
                            .background(DIVIDER)
                    )
                }
                StepRow(
                    step = step,
                    open = openStep == step.callId.ifBlank { step.title },
                    onToggle = {
                        val key = step.callId.ifBlank { step.title }
                        openStep = if (openStep == key) null else key
                    }
                )
            }
        }
    }
}

/** One step: its sentence, why it failed when it did, and its own numbers when opened. */
@Composable
private fun StepRow(
    step: SettledStep,
    open: Boolean,
    onToggle: () -> Unit
) {
    val failed = step.status == FAILED.name
    // Two states beside failed that are neither done nor failed: a step that ran and found
    // nothing, and a step the turn ended on without an answer.
    val empty = step.status == EMPTY.name
    val unreported = step.status == UNREPORTED.name
    val detail = step.detail.ifBlank { step.facts.joinToString(" · ") }
    val canOpen = detail.isNotBlank()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = ROW_IN_CARD)
            .clickable(enabled = canOpen) { onToggle() }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = titleForDisplay(step.title),
                    style = STEP_STYLE,
                    color = if (
                        step.status == PENDING.name ||
                        step.status == DECLINED.name ||
                        unreported
                    ) {
                        SECONDARY
                    } else {
                        BODY
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (empty || unreported) {
                    // The same row, the same 8 dp rhythm: a word instead of the failure dot,
                    // because there is nothing to open and nothing went wrong.
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (empty) "لا نتائج" else "بلا رد",
                        style = DETAIL_STYLE,
                        color = SECONDARY,
                        maxLines = 1
                    )
                }
                if (failed) {
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.size(8.dp).background(ACCENT, CircleShape))
                }
            }
            if (failed && step.declined.isBlank()) {
                // Why it failed, in the accent, on its own line inside the same block.
                Text(
                    text = failureReason(step),
                    style = DETAIL_STYLE,
                    color = ACCENT,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (open && canOpen) {
                Text(
                    text = detail,
                    style = DETAIL_STYLE,
                    color = ACCENT,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Icon(
            imageVector = if (open) Icons.Outlined.KeyboardArrowDown
            else Icons.Outlined.KeyboardArrowLeft,
            contentDescription = if (canOpen) (if (open) "اقفل" else "افتح") else null,
            tint = MUTED,
            modifier = Modifier.size(16.dp)
        )
    }
}

/** Three dots breathing in turn, the accent at full strength in the middle of each wave. */
@Composable
private fun PulseDots() {
    val transition = rememberInfiniteTransition()
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200),
            repeatMode = RepeatMode.Restart
        )
    )
    Row(horizontalArrangement = Arrangement.spacedBy(DOT_GAP)) {
        repeat(3) { index ->
            // Each dot peaks a third of the cycle after the one to its left, so the wave travels.
            val shifted = (phase + index / 3f) % 1f
            val alpha = DOT_MIN_ALPHA + (1f - DOT_MIN_ALPHA) * pulse(shifted)
            Box(
                Modifier
                    .size(DOT_SIZE)
                    .background(ACCENT.copy(alpha = alpha), CircleShape)
            )
        }
    }
}

/** How bright a dot is at [t] through the cycle: a short rise, a short fall, then it waits. */
private fun pulse(t: Float): Float {
    val rise = 0.25f
    return when {
        t < rise -> t / rise
        t < rise * 2 -> 1f - (t - rise) / rise
        else -> 0f
    }
}

/** The seconds, in a slot wide enough for two digits so the row never changes width. */
@Composable
private fun SecondsSlot(seconds: Long) {
    Text(
        text = "$seconds ث",
        // A number and its unit are one left-to-right token: laid out right to left the unit would
        // come first and the row would read «ث 1».
        style = TIMER_STYLE.copy(textDirection = TextDirection.Ltr),
        color = SECONDARY,
        maxLines = 1,
        textAlign = TextAlign.End,
        modifier = Modifier.width(TIMER_SLOT)
    )
}

/** Whole seconds since the turn started, ticking only while it is still running. */
@Composable
private fun rememberElapsedSeconds(startedAt: Long, endedAt: Long, running: Boolean): Long {
    var now by remember(startedAt) { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(startedAt, endedAt, running) {
        while (running && endedAt <= 0L) {
            now = System.currentTimeMillis()
            delay(200)
        }
    }
    if (startedAt <= 0L) return 0L
    val end = if (endedAt > 0L) endedAt else now
    return ((end - startedAt).coerceAtLeast(0L)) / 1000L
}

/**
 * The one line a settled turn shows.
 *
 * Arabic counts its seconds in three shapes, and a line that says «1 ثوان» reads like a machine
 * wrote it: one second is «ثانية واحدة», two are «ثانيتين», three to ten are «ثوان», and eleven and
 * up go back to «ثانية».
 */
internal fun thinkingLine(seconds: Int): String {
    if (seconds <= 0) return "تم التفكير"
    val counted = when {
        seconds == 1 -> "ثانية واحدة"
        seconds == 2 -> "ثانيتين"
        seconds in 3..10 -> "$seconds ثوان"
        else -> "$seconds ثانية"
    }
    return "تم التفكير في $counted"
}

/**
 * Why a step failed, in the app's own words.
 *
 * The tool's own line is kept in the step's detail and is never printed as-is, but a failure is the
 * one case where the reason has to reach the person, so the app says what it knows: the step failed
 * and here is the short reason the app attached to it.
 */
private fun failureReason(step: SettledStep): String =
    step.detail.ifBlank { "الخطوة ما كمّلتش، جرّبها تاني" }

private val FAILED = dev.musaed.app.data.StepStatus.FAILED
private val PENDING = dev.musaed.app.data.StepStatus.PENDING
private val DECLINED = dev.musaed.app.data.StepStatus.DECLINED
private val EMPTY = dev.musaed.app.data.StepStatus.EMPTY
private val UNREPORTED = dev.musaed.app.data.StepStatus.UNREPORTED

/** The approved palette, as constants so a theme token cannot quietly replace one of them. */
private val CARD = Color(0xFF3A3935)
private val ACCENT = Color(0xFFC8613E)
private val SECONDARY = Color(0xFFA29E93)
private val MUTED = Color(0xFF7F7D78)
private val BODY = Color(0xFFECEBE6)
private val DIVIDER = Color(0xFF2A2925)

/** Noto Sans Arabic is what Android resolves Arabic to, and it is what the design was drawn in. */
private val ARABIC = FontFamily.SansSerif

private val LABEL_STYLE = TextStyle(
    fontFamily = ARABIC,
    fontSize = 17.sp,
    lineHeight = 22.sp,
    fontWeight = FontWeight.Normal
)
private val STEP_STYLE = TextStyle(
    fontFamily = ARABIC,
    fontSize = 15.sp,
    lineHeight = 20.sp,
    fontWeight = FontWeight.Normal
)
private val TIMER_STYLE = TextStyle(
    fontFamily = ARABIC,
    fontSize = 14.5.sp,
    lineHeight = 20.sp,
    fontWeight = FontWeight.Medium
)
private val DETAIL_STYLE = TextStyle(
    fontFamily = ARABIC,
    fontSize = 13.sp,
    lineHeight = 18.sp,
    fontWeight = FontWeight.Normal
)

/** 56 dp, measured off the design at 112 px on a 2x frame. */
private val ROW_HEIGHT = 56.dp
private val ROW_IN_CARD = 35.dp
/** 6 dp dots on the design's centre-to-centre rhythm, widened with them. */
private val DOT_SIZE = 6.dp
private val DOT_GAP = 4.dp
private val DOT_MIN_ALPHA = 0.35f
private val TIMER_SLOT = 42.dp
