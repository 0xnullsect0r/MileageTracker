package dev.nullsect0r.logbook.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import dev.nullsect0r.logbook.core.trip.DistanceSource
import dev.nullsect0r.logbook.ui.theme.LocalPalette
import dev.nullsect0r.logbook.ui.theme.Square
import dev.nullsect0r.logbook.ui.theme.Tokens
import dev.nullsect0r.logbook.ui.theme.Type

/** Column label: small caps-style, muted. The web app's `th` style. */
@Composable
fun Label(text: String, modifier: Modifier = Modifier) =
    Text(text.uppercase(), style = MaterialTheme.typography.labelSmall, color = LocalPalette.current.muted, modifier = modifier)

@Composable
fun Rule(modifier: Modifier = Modifier) =
    Box(modifier.fillMaxWidth().height(1.dp).background(LocalPalette.current.rule))

@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val p = LocalPalette.current
    Button(
        onClick = onClick, enabled = enabled, shape = Square,
        colors = ButtonDefaults.buttonColors(containerColor = p.ink, contentColor = p.paper),
        modifier = modifier.heightIn(min = Tokens.MinTouch),
    ) { Text(text, style = MaterialTheme.typography.labelLarge) }
}

@Composable
fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val p = LocalPalette.current
    OutlinedButton(
        onClick = onClick, enabled = enabled, shape = Square,
        colors = ButtonDefaults.outlinedButtonColors(contentColor = p.ink),
        modifier = modifier.heightIn(min = Tokens.MinTouch),
    ) { Text(text, style = MaterialTheme.typography.labelLarge) }
}

@Composable
fun Field(
    label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier,
    keyboard: KeyboardType = KeyboardType.Text, password: Boolean = false, mono: Boolean = false, supporting: String? = null,
) = OutlinedTextField(
    value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true, shape = Square,
    textStyle = if (mono) Type.reading() else MaterialTheme.typography.bodyLarge,
    keyboardOptions = KeyboardOptions(keyboardType = keyboard),
    visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
    supportingText = supporting?.let { { Text(it) } },
    modifier = modifier.fillMaxWidth(),
)

/** A small square swatch in a category colour, as on the web log. */
@Composable
fun Swatch(color: Color) = Box(Modifier.size(10.dp).background(color, Square))

/**
 * Where a trip's distance came from, on every trip row (PLAN §2): GPS estimate (`~`),
 * the car's odometer, or a manual reading.
 */
@Composable
fun SourceTag(source: String?, estimated: Boolean) {
    val p = LocalPalette.current
    val (text, color) = when (source) {
        DistanceSource.CAR.name -> "ODOMETER" to p.personal
        DistanceSource.MANUAL.name -> "MANUAL" to p.ink
        DistanceSource.GPS.name -> (if (estimated) "~GPS" else "GPS") to p.signal
        else -> return
    }
    Text(
        text, style = MaterialTheme.typography.labelSmall, color = color,
        modifier = Modifier.border(1.dp, color, Square).padding(horizontal = 5.dp, vertical = 1.dp),
    )
}

/** A choice row: a whole-width tap target with the current choice marked in signal. */
@Composable
fun ChoiceRow(text: String, selected: Boolean, onClick: () -> Unit, swatch: Color? = null) {
    val p = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = Tokens.MinTouch).clickable(role = Role.RadioButton, onClick = onClick)
            .border(1.dp, if (selected) p.signal else p.rule, Square).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        swatch?.let { Swatch(it) }
        Text(text, style = MaterialTheme.typography.bodyLarge, color = p.ink, modifier = Modifier.weight(1f))
        if (selected) Text("SELECTED", style = MaterialTheme.typography.labelSmall, color = p.signal)
    }
}

@Composable
fun Section(title: String, content: @Composable () -> Unit) = Column(Modifier.fillMaxWidth().widthIn(max = 640.dp)) {
    Label(title, Modifier.padding(bottom = 8.dp))
    content()
}

@Composable
fun categoryColor(kind: String?, isBusiness: Boolean): Color {
    val p = LocalPalette.current
    return when {
        kind == "TRIP" && isBusiness -> p.business
        kind == "TRIP" -> p.personal
        kind == "GAS" || kind == "FUEL" -> p.gas
        kind == "SERVICE" -> p.service
        else -> p.info
    }
}
