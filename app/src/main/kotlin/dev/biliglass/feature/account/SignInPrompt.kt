package dev.biliglass.feature.account

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles

/** Anonymous state for an entire destination. Leave navigation and public actions to its host. */
@Composable
fun SignInPrompt(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    icon: ImageVector = BiliIcons.Person,
    secondaryText: String? = null,
    onSecondary: (() -> Unit)? = null,
    onLogin: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 28.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 320.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier.size(92.dp).background(colors.inset, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = colors.textSecondary,
                    modifier = Modifier.size(40.dp),
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(title, style = TextStyles.title, color = colors.text, textAlign = TextAlign.Center)
            Text(message, style = TextStyles.bodyCompact, color = colors.textSecondary, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(24.dp))
        Column(
            modifier = Modifier.width(220.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GlassButton(
                text = "去登录",
                onClick = onLogin,
                modifier = Modifier.fillMaxWidth(),
                fillWidth = true,
            )
            if (secondaryText != null && onSecondary != null) {
                GlassButton(
                    text = secondaryText,
                    onClick = onSecondary,
                    modifier = Modifier.fillMaxWidth(),
                    prominent = false,
                    fillWidth = true,
                )
            }
        }
    }
}
