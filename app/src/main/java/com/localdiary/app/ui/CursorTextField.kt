package com.localdiary.app.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.first

internal val EditorCursorBottomGap = 28.sp * 1.5f

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CursorTextField(
    value: TextFieldState,
    inputTransformation: InputTransformation,
    enabled: Boolean,
    requestFocus: Boolean,
    onFocusHandled: () -> Unit,
    onFocused: () -> Unit,
    scrollInteractions: InteractionSource,
    modifier: Modifier = Modifier,
) {
    val focus = remember { FocusRequester() }
    val bringIntoView = remember { BringIntoViewRequester() }
    var focused by remember { mutableStateOf(false) }
    var textLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val dragged = scrollInteractions.collectIsDraggedAsState()
    val keyboardBottom = WindowInsets.ime.getBottom(LocalDensity.current)
    val lineHeight = with(LocalDensity.current) { 28.sp.toDp() }
    val bottomGap = with(LocalDensity.current) { EditorCursorBottomGap.toPx() }

    LaunchedEffect(requestFocus, enabled) {
        if (requestFocus && enabled) {
            focus.requestFocus()
            onFocusHandled()
        }
    }
    // Follow editing events, never scroll position or save-state recompositions.
    LaunchedEffect(value.text.toString(), value.selection, focused, enabled, keyboardBottom) {
        if (!enabled || !focused || dragged.value) return@LaunchedEffect
        withFrameNanos { }
        val layout = snapshotFlow { textLayout }.first { it?.layoutInput?.text?.text == value.text.toString() }!!
        val cursor = layout.getCursorRect(value.selection.end)
        bringIntoView.bringIntoView(Rect(cursor.left, cursor.top, cursor.right, cursor.bottom + bottomGap))
    }
    BasicTextField(value, inputTransformation = inputTransformation, enabled = enabled,
        textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp, lineHeight = 28.sp,
            color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        onTextLayout = { textLayout = it() },
        modifier = modifier.fillMaxWidth().heightIn(min = lineHeight).focusRequester(focus)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused()
            }.bringIntoViewRequester(bringIntoView),
        decorator = { input ->
            Box {
                if (value.text.isEmpty()) Text("记录这一天…", fontSize = 17.sp, lineHeight = 28.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                input()
            }
        })
}
