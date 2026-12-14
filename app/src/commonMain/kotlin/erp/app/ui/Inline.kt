package erp.app.ui

import androidx.compose.foundation.background
import erp.core.text.tr
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import erp.core.model.Money

/**
 * Yerinde düzenlenebilir metin. Tıklayınca kutuya dönüşür; Enter kaydeder, Esc vazgeçer,
 * başka yere tıklamak da kaydeder. [validate] null dönerse kaydetmez ve kutuyu kırmızı gösterir.
 */
@Composable
fun <T> InlineEditor(
    display: String,
    editText: String,
    parse: (String) -> T?,
    onCommit: (T) -> Unit,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    align: TextAlign = TextAlign.Start,
    width: androidx.compose.ui.unit.Dp? = null,
) {
    var editing by remember { mutableStateOf(false) }
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val textStyle = style.merge(TextStyle(color = if (color != Color.Unspecified) color else MaterialTheme.colorScheme.onSurface, textAlign = align))
    // Telefonda uzun adlar (ekstredeki işyeri adları gibi) kesilmez: satıra kayar, düzenleme kutusu da
    // satırın genişliğini alıp gerekirse birkaç satıra açılır. Sabit [width] yalnızca geniş ekranda uygulanır.
    val touch = LocalCompact.current
    val wrap = touch && align == TextAlign.Start

    if (!editing) {
        Row(
            modifier.clip(RoundedCornerShape(8.dp))
                .background(if (hovered) MaterialTheme.colorScheme.primary.copy(alpha = 0.08f) else Color.Transparent)
                .hoverable(source).pointerHoverIcon(PointerIcon.Text)
                .clickable(source, null) { editing = true }
                .padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(display, style = textStyle, maxLines = if (wrap) 3 else 1, overflow = TextOverflow.Ellipsis,
                modifier = when {
                    wrap -> Modifier.weight(1f, fill = false)
                    width != null -> Modifier.widthIn(max = width)
                    else -> Modifier
                })
            // Dokunmatikte fareyle üzerine gelinmez: düzenlenebildiği soluk bir kalemle belli olur
            if (hovered || touch) {
                Spacer(Modifier.width(4.dp))
                Icon(Ico.Edit, tr("Düzenle", "Edit"), Modifier.size(if (touch) 12.dp else 14.dp),
                    tint = MaterialTheme.colorScheme.primary.copy(alpha = if (hovered) 1f else 0.45f))
            }
        }
        return
    }

    val field = rememberTextFieldState(editText, TextRange(0, editText.length))
    val text = field.text.toString()
    val parsed = parse(text)
    val focus = remember { FocusRequester() }
    var hadFocus by remember { mutableStateOf(false) }
    fun commit() {
        if (!editing) return
        // Geçersiz değişiklik sessizce atılmaz: kutu kırmızı çerçeveyle açık kalır (Esc ya da eski değer vazgeçer)
        if (parsed == null && text != editText) return
        parsed?.let(onCommit)
        editing = false
    }
    BasicTextField(
        field,
        // Telefonda çok satırlı: uzun ad baştan sona görünür. Satır sonu girilemez; klavyedeki "Bitti" kaydeder.
        lineLimits = if (wrap) TextFieldLineLimits.MultiLine(1, 4) else TextFieldLineLimits.SingleLine,
        inputTransformation = if (wrap) NoNewlines else null,
        textStyle = textStyle,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        onKeyboardAction = { commit() },
        modifier = modifier
            .then(when {
                wrap -> Modifier.fillMaxWidth()
                width != null -> Modifier.width(width)
                else -> Modifier.widthIn(min = 120.dp)
            })
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.5.dp, if (parsed == null) Semantic.danger else MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp)
            .focusRequester(focus)
            .onFocusChanged { f -> if (f.isFocused) hadFocus = true else if (hadFocus) commit() }
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (e.key) {
                    Key.Enter, Key.NumPadEnter -> { commit(); true }
                    Key.Escape -> { editing = false; true }
                    else -> false
                }
            },
    )
    LaunchedEffect(Unit) { focus.requestFocus() }
}

/** Çok satırlı düzenleme kutusunda yapıştırılan ya da yazılan satır sonlarını boşluğa çevirir. */
private val NoNewlines = InputTransformation {
    val t = asCharSequence()
    if (t.any { it == '\n' || it == '\r' }) replace(0, length, t.toString().replace(Regex("[\r\n]+"), " "))
}

@Composable
fun InlineText(value: String, onCommit: (String) -> Unit, modifier: Modifier = Modifier, style: TextStyle = LocalTextStyle.current,
               color: Color = Color.Unspecified, width: androidx.compose.ui.unit.Dp? = null) =
    InlineEditor(value, value, { it.trim().takeIf(String::isNotEmpty) }, onCommit, modifier, style, color, width = width)

@Composable
fun InlineMoney(value: Money, display: String, onCommit: (Money) -> Unit, modifier: Modifier = Modifier, style: TextStyle = LocalTextStyle.current,
                color: Color = Color.Unspecified) =
    InlineEditor(display, value.input(), ::parseMoneyInput, onCommit, modifier, style, color, TextAlign.End, width = null)

/** Tek satırlık hızlı giriş kutusu (yer tutucu yazılı, Enter ile gönderir). */
@Composable
fun QuickField(
    value: String, onChange: (String) -> Unit, placeholder: String, onSubmit: () -> Unit,
    modifier: Modifier = Modifier, leading: androidx.compose.ui.graphics.vector.ImageVector? = null,
    prefix: String? = null,
) {
    val field = rememberSyncedTextFieldState(value, onChange)
    Row(
        modifier.clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) { Icon(leading, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant); Spacer(Modifier.width(8.dp)) }
        if (prefix != null) {
            Text(prefix, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
            Spacer(Modifier.width(6.dp))
        }
        Box(Modifier.weight(1f)) {
            if (field.text.isEmpty()) Text(placeholder, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicTextField(
                field, lineLimits = TextFieldLineLimits.SingleLine,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                onKeyboardAction = { onSubmit() },
                modifier = Modifier.fillMaxWidth().onPreviewKeyEvent { e ->
                    if (e.type == KeyEventType.KeyDown && (e.key == Key.Enter || e.key == Key.NumPadEnter)) { onSubmit(); true } else false
                },
            )
        }
    }
}

/**
 * Dışarıdan [value]/[onChange] ile yönetilen alanlar için TextFieldState köprüsü: yazılan metin [onChange]'e
 * gider, [value] dışarıdan değişirse (ör. form temizlenince) kutu da güncellenir.
 */
@Composable
fun rememberSyncedTextFieldState(value: String, onChange: (String) -> Unit): TextFieldState {
    val field = rememberTextFieldState(value)
    val latestOnChange by rememberUpdatedState(onChange)
    val latestValue by rememberUpdatedState(value)
    LaunchedEffect(field) { snapshotFlow { field.text.toString() }.collect { if (it != latestValue) latestOnChange(it) } }
    LaunchedEffect(value) { if (field.text.toString() != value) field.edit { replace(0, length, value) } }
    return field
}
