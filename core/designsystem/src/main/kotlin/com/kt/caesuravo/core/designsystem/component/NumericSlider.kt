package com.kt.caesuravo.core.designsystem.component

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import com.kt.caesuravo.core.resources.R
import java.math.BigDecimal
import java.math.RoundingMode

/** Treat keyboard values as decimal ticks, independent of floating-point slider rounding. */
internal class SliderNumbers(range: ClosedFloatingPointRange<Float>, steps: Int, scale: Int) {
    private val factor = scale.toBigDecimal()
    private fun decimal(value: Float) = value.toString().toBigDecimal().multiply(factor)
        .setScale(5, RoundingMode.HALF_UP).stripTrailingZeros()
    private val min = decimal(range.start)
    private val max = decimal(range.endInclusive)
    private val tick = if (steps > 0) (max - min).divide((steps + 1).toBigDecimal(), 5, RoundingMode.HALF_UP)
        .stripTrailingZeros() else null
    val whole = tick != null && tick.scale() <= 0 && min.scale() <= 0
    val limits = "${min.toPlainString()} – ${max.toPlainString()}"
    val increment = tick?.toPlainString()

    fun format(value: Float) = decimal(value).toPlainString()

    fun parse(input: String): Float? {
        val text = input.trim().replace(',', '.')
        if (text.length !in 1..16 || !text.matches(Regex("-?[0-9]*[.]?[0-9]+"))) return null
        val n = text.toBigDecimalOrNull() ?: return null
        if (n < min || n > max) return null
        if (tick != null && (n - min).remainder(tick).signum() != 0) return null
        return n.divide(factor).toFloat()
    }
}

@Composable
fun NumericSlider(
    label: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    steps: Int = 0,
    enabled: Boolean = true,
    scale: Int = 1,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    var editing by remember(label) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Slider(value, onValueChange, modifier = Modifier.weight(1f).semantics { contentDescription = label }.then(modifier),
            enabled = enabled, valueRange = valueRange, steps = steps, onValueChangeFinished = onValueChangeFinished)
        IconButton(enabled = enabled, onClick = { editing = true }) {
            Icon(Icons.Outlined.Keyboard, contentDescription = stringResource(R.string.numeric_enter, label))
        }
    }
    if (!editing || !enabled) return
    val numbers = remember(valueRange, steps, scale) { SliderNumbers(valueRange, steps, scale) }
    val focus = remember { FocusRequester() }
    var input by remember {
        val initial = numbers.format(value)
        mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length)))
    }
    val parsed = numbers.parse(input.text)
    fun applyValue() {
        if (parsed == null) return
        editing = false
        onValueChange(parsed)
        onValueChangeFinished?.invoke()
    }
    AlertDialog(
        onDismissRequest = { editing = false },
        title = { Text(label) },
        text = {
            OutlinedTextField(
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                value = input,
                onValueChange = { input = it },
                singleLine = true,
                isError = parsed == null,
                label = { Text(numbers.limits) },
                supportingText = {
                    numbers.increment?.let { Text(stringResource(R.string.numeric_step, it)) }
                },
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (numbers.whole) KeyboardType.Number else KeyboardType.Decimal,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { applyValue() }),
            )
            LaunchedEffect(Unit) { focus.requestFocus() }
        },
        confirmButton = { TextButton(onClick = ::applyValue, enabled = parsed != null) { Text(stringResource(android.R.string.ok)) } },
        dismissButton = { TextButton(onClick = { editing = false }) { Text(stringResource(android.R.string.cancel)) } },
    )
}
