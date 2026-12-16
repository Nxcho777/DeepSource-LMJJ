package cl.duoc.deepsource.ui.component

import androidx.compose.ui.graphics.drawscope.Stroke

import androidx.compose.ui.graphics.StrokeCap

import androidx.compose.ui.geometry.Size

import androidx.compose.ui.geometry.Offset

import androidx.compose.material3.LocalContentColor

import androidx.compose.foundation.layout.size

import androidx.compose.foundation.layout.Row

import androidx.compose.foundation.Canvas

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cl.duoc.deepsource.ui.theme.DeepSourceInk
import cl.duoc.deepsource.ui.theme.DeepSourceRedAccent01
import cl.duoc.deepsource.ui.theme.DeepSourceRedAccent03
import cl.duoc.deepsource.ui.theme.DeepSourceRedAccent04
import cl.duoc.deepsource.ui.theme.DeepSourceTeal
import cl.duoc.deepsource.ui.theme.DeepSourceTealAccentOverlay12
import cl.duoc.deepsource.ui.theme.DeepSourceTextMuted
import cl.duoc.deepsource.ui.theme.DeepSourceWhiteOverlay10

internal enum class OutlineAction { Secondary, Edit, Delete }

internal enum class ActionGlyph {
    Refresh, Add, Edit, Delete
}

@Composable
private fun ActionIcon(glyph: ActionGlyph) {
    val tint = LocalContentColor.current

    Canvas(Modifier.size(16.dp)) {
        val stroke = 1.6.dp.toPx()

        fun point(x: Float, y: Float): Offset =
            Offset(size.width * x, size.height * y)

        fun line(x1: Float, y1: Float, x2: Float, y2: Float) {
            drawLine(
                color = tint,
                start = point(x1, y1),
                end = point(x2, y2),
                strokeWidth = stroke,
                cap = StrokeCap.Round
            )
        }

        when (glyph) {
            ActionGlyph.Add -> {
                line(.50f, .16f, .50f, .84f)
                line(.16f, .50f, .84f, .50f)
            }

            ActionGlyph.Refresh -> {
                val arcSize = Size(
                    size.width * .70f,
                    size.height * .70f
                )

                drawArc(
                    tint, 180f, 135f, false,
                    topLeft = point(.15f, .15f),
                    size = arcSize,
                    style = Stroke(stroke, cap = StrokeCap.Round)
                )

                drawArc(
                    tint, 0f, 135f, false,
                    topLeft = point(.15f, .15f),
                    size = arcSize,
                    style = Stroke(stroke, cap = StrokeCap.Round)
                )

                line(.75f, .25f, .88f, .38f)
                line(.88f, .15f, .88f, .38f)
                line(.65f, .38f, .88f, .38f)

                line(.25f, .75f, .12f, .62f)
                line(.12f, .85f, .12f, .62f)
                line(.35f, .62f, .12f, .62f)
            }

            ActionGlyph.Edit -> {
                line(.15f, .85f, .21f, .60f)
                line(.21f, .60f, .69f, .12f)
                line(.69f, .12f, .88f, .31f)
                line(.88f, .31f, .40f, .79f)
                line(.40f, .79f, .15f, .85f)
                line(.60f, .21f, .79f, .40f)
            }

            ActionGlyph.Delete -> {
                line(.13f, .25f, .87f, .25f)
                line(.36f, .12f, .64f, .12f)
                line(.36f, .12f, .36f, .25f)
                line(.64f, .12f, .64f, .25f)
                line(.24f, .25f, .30f, .87f)
                line(.76f, .25f, .70f, .87f)
                line(.30f, .87f, .70f, .87f)
                line(.42f, .39f, .44f, .72f)
                line(.58f, .39f, .56f, .72f)
            }
        }
    }
}

@Composable
private fun ActionLabel(
    text: String,
    glyph: ActionGlyph?,
    fontSize: TextUnit,
    fontWeight: FontWeight?,
    color: Color = Color.Unspecified
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (glyph != null) {
            ActionIcon(glyph)
        }

        Text(
            text,
            color = color,
            fontSize = fontSize,
            fontWeight = fontWeight,
            textAlign = TextAlign.Center
        )
    }
}


private val CompactActionPadding = PaddingValues(
    horizontal = 10.dp,
    vertical = 6.dp
)

@Composable
internal fun BalancedActions(content: @Composable () -> Unit) {
    Layout(
        content = content,
        modifier = Modifier.fillMaxWidth()
    ) { actions, constraints ->
        if (actions.isEmpty()) {
            return@Layout layout(
                constraints.minWidth,
                constraints.minHeight
            ) {}
        }

        val gap = 8.dp.roundToPx()
        val width = constraints.maxWidth
        val halfWidth = ((width - gap) / 2).coerceAtLeast(0)

        val sideBySide = actions.size == 2 && actions.all {
            halfWidth >= maxOf(
                48.dp.roundToPx(),
                it.maxIntrinsicWidth(Constraints.Infinity)
            )
        }

        val actionWidth = if (sideBySide) halfWidth else width

        val buttons = actions.map {
            it.measure(Constraints.fixedWidth(actionWidth))
        }

        val rowHeight = maxOf(
            48.dp.roundToPx(),
            buttons.maxOf { it.height }
        )

        val height = if (sideBySide) {
            rowHeight
        } else {
            buttons.sumOf {
                maxOf(48.dp.roundToPx(), it.height)
            } + gap * (buttons.size - 1)
        }

        layout(width, height) {
            var offsetY = 0

            buttons.forEachIndexed { index, button ->
                if (sideBySide) {
                    button.placeRelative(
                        index * (actionWidth + gap),
                        (rowHeight - button.height) / 2
                    )
                } else {
                    val slotHeight = maxOf(
                        48.dp.roundToPx(),
                        button.height
                    )

                    button.placeRelative(
                        0,
                        offsetY + (slotHeight - button.height) / 2
                    )

                    offsetY += slotHeight + gap
                }
            }
        }
    }
}

@Composable
internal fun OutlineActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    action: OutlineAction = OutlineAction.Secondary,
    enabled: Boolean = true,
    shape: Shape = RoundedCornerShape(12.dp),
    contentPadding: PaddingValues = CompactActionPadding,
    fontSize: TextUnit = 13.sp,
    fontWeight: FontWeight? = null,
    glyph: ActionGlyph? = null
) {
    val (tint, outline) = when (action) {
        OutlineAction.Secondary ->
            DeepSourceTextMuted to DeepSourceWhiteOverlay10

        OutlineAction.Edit ->
            DeepSourceTeal to DeepSourceTealAccentOverlay12

        OutlineAction.Delete ->
            DeepSourceRedAccent04 to DeepSourceRedAccent01
    }

    OutlinedButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = shape,
        contentPadding = contentPadding,
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = tint
        ),
        border = BorderStroke(
            1.dp,
            if (enabled) outline else DeepSourceWhiteOverlay10
        )
    ) {
        ActionLabel(text, glyph, fontSize, fontWeight)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DialogActions(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    FlowRow(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(
            8.dp, Alignment.End
        ),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        content()
    }
}

@Composable
internal fun DialogTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    textColor: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
    shape: Shape = ButtonDefaults.textShape,
    colors: ButtonColors = ButtonDefaults.textButtonColors()
) {
    TextButton(
        onClick,
        modifier.heightIn(min = 48.dp),
        enabled,
        shape,
        colors
    ) {
        Text(
            text,
            color = textColor,
            fontWeight = fontWeight,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
internal fun DialogPrimaryButton(
    text: String,
    onClick: () -> Unit,
    colors: ButtonColors = ButtonDefaults.buttonColors(
        containerColor = DeepSourceTeal,
        contentColor = DeepSourceInk
    ),
    shape: Shape = ButtonDefaults.shape,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    textColor: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
    glyph: ActionGlyph? = null
) {
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = shape,
        colors = colors,
        contentPadding = CompactActionPadding
    ) {
        ActionLabel(text, glyph, 13.sp, fontWeight, textColor)
    }
}

@Composable
internal fun ConfirmDeleteButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    DialogPrimaryButton(
        text,
        onClick,
        modifier = modifier,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(
            containerColor = DeepSourceRedAccent03,
            contentColor = DeepSourceInk
        )
    )
}
