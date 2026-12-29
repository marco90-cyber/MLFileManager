package com.marco90.mlfilemanager.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.marco.mltheme.MLSwitch

/** Coppia di colori (sfondo, simbolo) per chiaro e scuro. */
data class Tone(val lightBg: Color, val lightFg: Color, val darkBg: Color, val darkFg: Color)

@Composable
fun isDark() = MaterialTheme.colorScheme.surface.luminance() < 0.4f

@Composable
fun Tone.bg() = if (isDark()) darkBg else lightBg
@Composable
fun Tone.fg() = if (isDark()) darkFg else lightFg

object Tones {
    val blue = Tone(Color(0xFFD6E8F7), Color(0xFF0B4F7C), Color(0xFF0E3A5A), Color(0xFFB7DBF7))
    val purple = Tone(Color(0xFFEBDDFF), Color(0xFF4A2A8C), Color(0xFF3B2470), Color(0xFFDCC8FF))
    val teal = Tone(Color(0xFFCDEFE6), Color(0xFF0B5545), Color(0xFF0D4237), Color(0xFFA6E6D4))
    val red = Tone(Color(0xFFFFDAD6), Color(0xFF8C1D18), Color(0xFF6E1C17), Color(0xFFFFB4AB))
    val indigo = Tone(Color(0xFFD8E2FF), Color(0xFF1D3F8A), Color(0xFF223A73), Color(0xFFC4D3FF))
    val green = Tone(Color(0xFFDCF0C8), Color(0xFF2F5A10), Color(0xFF26451A), Color(0xFFC1E6A3))
    val slate = Tone(Color(0xFFE0E4EC), Color(0xFF33404F), Color(0xFF333A44), Color(0xFFD3DAE5))
    val pink = Tone(Color(0xFFF6DCE8), Color(0xFF6E2350), Color(0xFF5A2142), Color(0xFFF5C2DA))
    val orange = Tone(Color(0xFFFFE0C2), Color(0xFF7A3E00), Color(0xFF5E3410), Color(0xFFFFCB9A))
}

@Composable
fun ToneIcon(icon: ImageVector, tone: Tone, size: Dp = 40.dp, corner: Dp = 14.dp, iconSize: Dp = 22.dp) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(corner)).background(tone.bg()),
        contentAlignment = Alignment.Center
    ) { Icon(icon, null, tint = tone.fg(), modifier = Modifier.size(iconSize)) }
}

/** Segno di spunta al posto dell'icona per gli elementi selezionati. */
@Composable
fun SelectedMark(size: Dp = 40.dp) {
    val cs = MaterialTheme.colorScheme
    Box(Modifier.size(size).clip(RoundedCornerShape(14.dp)).background(cs.primary), contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.Check, null, tint = cs.onPrimary)
    }
}

/** Titolo di sezione colorato (come nelle impostazioni delle MLapps). */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(start = 32.dp, top = 18.dp, bottom = 8.dp)
    )
}

/** Scheda arrotondata da 28 dp. */
@Composable
fun MLCard(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.surfaceContainer, content: @Composable () -> Unit) {
    Column(
        modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(color).padding(18.dp)
    ) { content() }
}

@Composable
fun Dot(color: Color) {
    Box(Modifier.size(10.dp).clip(CircleShape).background(color))
}

/** Angoli di una riga in un elenco a gruppo: 24 dp in cima e in fondo, 4 dp in mezzo. */
fun groupShape(i: Int, size: Int) = RoundedCornerShape(
    topStart = if (i == 0) 24.dp else 4.dp, topEnd = if (i == 0) 24.dp else 4.dp,
    bottomStart = if (i == size - 1) 24.dp else 4.dp, bottomEnd = if (i == size - 1) 24.dp else 4.dp
)

@Composable
fun Loading() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

/** Un'azione della barra in basso (Copia, Taglia, Elimina...). */
class BarItem(val label: String, val icon: ImageVector, val enabled: Boolean = true, val onClick: () -> Unit)

/** Barra delle azioni sugli elementi selezionati (telefono e altri dispositivi). */
@Composable
fun SelectionActionBar(items: List<BarItem>) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().height(72.dp).shadow(8.dp, RoundedCornerShape(28.dp)).clip(RoundedCornerShape(28.dp))
            .background(cs.surfaceContainerHighest).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        items.forEach { a ->
            // Le azioni non disponibili (es. Rinomina con più elementi) restano in grigio
            val color = if (a.enabled) cs.onSurface else cs.onSurface.copy(alpha = .38f)
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(20.dp))
                    .then(if (a.enabled) Modifier.clickable(onClick = a.onClick) else Modifier).padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(a.icon, null, tint = color)
                Text(a.label, style = MaterialTheme.typography.labelMedium, color = color)
            }
        }
    }
}

/** Barra scura «Annulla / Incolla qui» per gli elementi copiati o tagliati. */
@Composable
fun PasteBar(title: String, subtitle: String, onCancel: () -> Unit, onPaste: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().shadow(8.dp, RoundedCornerShape(28.dp)).clip(RoundedCornerShape(28.dp))
            .background(cs.inverseSurface).padding(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title, color = cs.inverseOnSurface, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text(subtitle, color = cs.inverseOnSurface.copy(alpha = .75f), style = MaterialTheme.typography.bodySmall)
        }
        TextButton(onClick = onCancel) { Text("Annulla", color = cs.inverseOnSurface) }
        Button(onClick = onPaste) { Text("Incolla qui") }
    }
}

/** Barra in alto delle schermate: Indietro (o Chiudi), titolo, riga piccola facoltativa e azioni a destra. */
@Composable
fun ScreenBar(
    title: String, onBack: () -> Unit, modifier: Modifier = Modifier, subtitle: String? = null, closing: Boolean = false,
    style: TextStyle = MaterialTheme.typography.titleLarge, onDark: Boolean = false, actions: @Composable RowScope.() -> Unit = {},
) {
    val color = if (onDark) Color.White else MaterialTheme.colorScheme.onSurface
    Row(modifier.fillMaxWidth().height(64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        BackButton(onBack, closing, color)
        Column(Modifier.weight(1f)) {
            Text(title, style = style, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrEmpty()) Text(
                subtitle, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (onDark) color.copy(alpha = .7f) else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        actions()
    }
}

@Composable
fun BackButton(onBack: () -> Unit, closing: Boolean = false, color: Color = MaterialTheme.colorScheme.onSurface) {
    IconButton(onClick = onBack) {
        Icon(if (closing) Icons.Outlined.Close else Icons.AutoMirrored.Filled.ArrowBack, if (closing) "Annulla selezione" else "Indietro", tint = color)
    }
}

/** Riga di una scheda: icona grande, titolo, spiegazione e qualcosa a destra. Sfondo e tocco si danno con [modifier]. */
@Composable
fun InfoRow(
    icon: ImageVector, tone: Tone, title: String, sub: String, modifier: Modifier = Modifier,
    titleColor: Color = MaterialTheme.colorScheme.onSurface, subLines: Int = 1, trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        ToneIcon(icon, tone, 44.dp, 16.dp, 24.dp)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium, color = titleColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = subLines, overflow = TextOverflow.Ellipsis)
        }
        trailing()
    }
}

/** Freccia a destra: la riga apre un'altra schermata. */
@Composable
fun Chevron() = Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)

/** Interruttore separato da una linea: la riga si tocca per conto suo. */
@Composable
fun SeparatedSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    Box(Modifier.width(1.dp).height(32.dp).background(MaterialTheme.colorScheme.outlineVariant))
    MLSwitch(checked = checked, onCheckedChange = onChange)
}

/** Messaggio al centro della schermata (vuoto, errore...). */
@Composable
fun CenterMessage(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant, action: String? = null, onAction: () -> Unit = {}, more: @Composable () -> Unit = {}) {
    Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text, color = color, textAlign = TextAlign.Center)
        if (action != null) TextButton(onClick = onAction, modifier = Modifier.padding(top = 8.dp)) { Text(action) }
        more()
    }
}

/** Domanda con un tasto che conferma e «Annulla». */
@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onDismiss: () -> Unit, danger: Boolean = false, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(confirm, color = if (danger) MaterialTheme.colorScheme.error else Color.Unspecified) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annulla") } }
    )
}
