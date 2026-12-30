package dev.biliglass.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassCard
import dev.biliglass.designsystem.components.GlassIconButton
import dev.biliglass.designsystem.glass.liquidGlassRimBrush
import dev.biliglass.designsystem.scaffold.GlassScaffold
import dev.biliglass.designsystem.scaffold.GlassTopBar
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.Dimens
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.navigation.LocalNavigator

@Composable
fun GlassPageScaffold(
    title: String,
    modifier: Modifier = Modifier,
    showBack: Boolean = true,
    onBack: (() -> Unit)? = null,
    largeTitle: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
    actionsInCapsule: Boolean = true,
    bottomBar: @Composable () -> Unit = {},
    overlay: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    val navigator = LocalNavigator.current
    GlassScaffold(
        modifier = modifier.fillMaxSize(),
        backgroundColor = Color.Transparent,
        largeTitle = largeTitle,
        topBar = {
            GlassTopBar(
                title = {
                    Text(
                        text = title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = if (showBack) {
                    {
                        GlassIconButton(
                            icon = BiliIcons.ArrowBack,
                            contentDescription = "返回",
                            onClick = { if (onBack != null) onBack() else navigator.navigateUp() },
                        )
                    }
                } else {
                    null
                },
                actions = actions,
                actionsInCapsule = actionsInCapsule,
            )
        },
        bottomBar = bottomBar,
        overlay = overlay,
        content = content,
    )
}

@Composable
fun SettingsGroup(
    title: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = ExtendedTheme.colors
    Column(modifier = modifier.fillMaxWidth()) {
        if (title != null) {
            Text(
                text = title,
                style = TextStyles.label,
                color = colors.textSecondary,
                modifier = Modifier.padding(start = 12.dp, bottom = 8.dp),
            )
        }
        GlassCard(
            modifier = Modifier.fillMaxWidth(),
            shape = Corners.lg,
            color = colors.card,
            content = content,
        )
    }
}

@Composable
fun GlassInputField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    enabled: Boolean = true,
    singleLine: Boolean = true,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    label: String? = null,
    leadingIcon: ImageVector? = null,
    trailing: (@Composable () -> Unit)? = null,
    supportingText: String? = null,
    isError: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Done,
    onImeAction: (() -> Unit)? = null,
    containerColor: Color? = null,
    focusRequester: FocusRequester? = null,
    onFocusChange: ((Boolean) -> Unit)? = null,
) {
    val colors = ExtendedTheme.colors
    val fieldColor = when (containerColor) {
        null -> colors.searchField
        colors.card -> colors.background
        else -> containerColor
    }
    var focused by remember { mutableStateOf(false) }
    Column(modifier = modifier) {
        if (label != null) {
            Text(
                text = label,
                style = TextStyles.label,
                color = if (isError) colors.warning else colors.textSecondary,
                modifier = Modifier.padding(start = 4.dp, bottom = 6.dp),
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            singleLine = singleLine,
            visualTransformation = visualTransformation,
            textStyle = TextStyles.bodyCompact.copy(color = if (enabled) colors.text else colors.textDisabled),
            cursorBrush = SolidColor(colors.accent),
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction),
            keyboardActions = KeyboardActions(
                onDone = { onImeAction?.invoke() },
                onNext = { onImeAction?.invoke() },
            ),
            modifier = Modifier
                .fillMaxWidth()
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                .onFocusChanged { state ->
                    focused = state.isFocused
                    onFocusChange?.invoke(state.isFocused)
                },
            decorationBox = { innerTextField ->
                val borderModifier = when {
                    isError -> Modifier.border(1.dp, colors.warning, Corners.md)
                    focused -> Modifier.border(1.dp, colors.text.copy(alpha = 0.40f), Corners.md)
                    else -> Modifier
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = Dimens.MinTouchTarget)
                        .clip(Corners.md)
                        .background(fieldColor)
                        .then(borderModifier)
                        .padding(
                            start = if (leadingIcon == null) 14.dp else 12.dp,
                            end = if (trailing == null) 14.dp else 2.dp,
                            top = 2.dp,
                            bottom = 2.dp,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (leadingIcon != null) {
                        Icon(
                            imageVector = leadingIcon,
                            contentDescription = null,
                            tint = colors.textSecondary,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Box(
                        modifier = Modifier.weight(1f).padding(vertical = 11.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (value.isEmpty() && placeholder != null) {
                            Text(
                                text = placeholder,
                                style = TextStyles.bodyCompact,
                                color = colors.textSecondary,
                            )
                        }
                        innerTextField()
                    }
                    trailing?.invoke()
                }
            },
        )
        if (supportingText != null) {
            Text(
                text = supportingText,
                style = TextStyles.footnote,
                color = if (isError) colors.warning else colors.textSecondary,
                modifier = Modifier.padding(start = 4.dp, top = 6.dp),
            )
        }
    }
}

@Composable
fun SecretInputField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    enabled: Boolean = true,
    supportingText: String? = null,
    imeAction: ImeAction = ImeAction.Done,
    onImeAction: (() -> Unit)? = null,
    containerColor: Color? = null,
) {
    var visible by remember { mutableStateOf(false) }
    GlassInputField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        placeholder = placeholder,
        enabled = enabled,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        label = label,
        trailing = {
            InlineTextAction(
                text = if (visible) "隐藏" else "显示",
                enabled = enabled,
                onClick = { visible = !visible },
            )
        },
        supportingText = supportingText,
        keyboardType = KeyboardType.Password,
        imeAction = imeAction,
        onImeAction = onImeAction,
        containerColor = containerColor,
    )
}

@Composable
fun InlineTextAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = ExtendedTheme.colors
    Box(
        modifier = modifier
            .heightIn(min = Dimens.MinTouchTarget)
            .clip(Corners.full)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = TextStyles.label,
            color = if (enabled) colors.accent else colors.textDisabled,
            maxLines = 1,
        )
    }
}

@Composable
fun StatusBanner(
    text: String,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
    containerColor: Color? = null,
) {
    val colors = ExtendedTheme.colors
    val tint = containerColor ?: if (isError) {
        colors.warning.copy(alpha = if (colors.isNightMode) 0.16f else 0.10f)
    } else {
        colors.accent.copy(alpha = if (colors.isNightMode) 0.16f else 0.09f)
    }
    GlassCard(
        modifier = modifier.fillMaxWidth(),
        shape = Corners.md,
        color = tint,
        elevation = 0.dp,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = text,
                style = TextStyles.bodyCompact,
                color = if (isError) colors.warning else colors.text,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
fun EmptyStateCard(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    actionText: String? = null,
    onAction: (() -> Unit)? = null,
    containerColor: Color? = null,
) {
    val colors = ExtendedTheme.colors
    GlassCard(
        modifier = modifier.fillMaxWidth(),
        shape = Corners.lg,
        color = containerColor ?: colors.card,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = title,
                style = TextStyles.title,
                color = colors.text,
                textAlign = TextAlign.Center,
            )
            Text(
                text = message,
                style = TextStyles.bodyCompact,
                color = colors.textSecondary,
                textAlign = TextAlign.Center,
            )
            if (actionText != null && onAction != null) {
                GlassButton(
                    text = actionText,
                    onClick = onAction,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = TextStyles.label,
        color = ExtendedTheme.colors.textSecondary,
        modifier = modifier.padding(horizontal = 4.dp),
    )
}
