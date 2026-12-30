package dev.biliglass.feature.interaction

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.RadioButton
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.biliglass.data.comments.AntiFraudResult
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassCheckbox
import dev.biliglass.designsystem.components.GlassConfirmDialog
import dev.biliglass.designsystem.components.GlassDialog
import dev.biliglass.designsystem.components.GlassTextField
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles

data class CommentReportReason(val id: Int, val label: String)

val CommentReportReasons: List<CommentReportReason> = listOf(
    CommentReportReason(9, "违法违规"),
    CommentReportReason(2, "色情"),
    CommentReportReason(10, "低俗"),
    CommentReportReason(12, "赌博诈骗"),
    CommentReportReason(23, "违法信息外链"),
    CommentReportReason(19, "涉政谣言"),
    CommentReportReason(22, "虚假不实信息"),
    CommentReportReason(20, "涉社会事件谣言"),
    CommentReportReason(7, "人身攻击"),
    CommentReportReason(15, "侵犯隐私"),
    CommentReportReason(1, "垃圾广告"),
    CommentReportReason(4, "引战"),
    CommentReportReason(5, "剧透"),
    CommentReportReason(3, "刷屏"),
    CommentReportReason(8, "视频不相关"),
    CommentReportReason(18, "违规抽奖"),
    CommentReportReason(17, "青少年不良信息"),
    CommentReportReason(0, "其他"),
)

/**
 * Hosts the reusable comment action dialogs. Callers pass only the currently active dialog state
 * and handle the resulting WriteOutcome themselves so uncertain writes are never auto-replayed.
 */
@Composable
fun ReplyActionDialogs(
    reportVisible: Boolean = false,
    onDismissReport: () -> Unit = {},
    onReport: (reasonType: Int, reasonDesc: String?, banUid: Boolean) -> Unit = { _, _, _ -> },
    translationMessage: String? = null,
    onDismissTranslation: () -> Unit = {},
    confirmTitle: String? = null,
    confirmMessage: String? = null,
    confirmLabel: String = "确定",
    onConfirm: (() -> Unit)? = null,
    onDismissConfirm: () -> Unit = {},
    antiFraudResult: AntiFraudResult? = null,
    onDismissAntiFraud: () -> Unit = {},
) {
    if (reportVisible) {
        ReplyReportDialog(
            onDismiss = onDismissReport,
            onSubmit = onReport,
        )
    }
    if (translationMessage != null) {
        ReplyTranslationNoticeDialog(
            message = translationMessage,
            onDismiss = onDismissTranslation,
        )
    }
    if (confirmTitle != null && confirmMessage != null && onConfirm != null) {
        ReplyConfirmDialog(
            title = confirmTitle,
            message = confirmMessage,
            confirmLabel = confirmLabel,
            onConfirm = onConfirm,
            onDismiss = onDismissConfirm,
        )
    }
    if (antiFraudResult != null) {
        ReplyAntiFraudDialog(
            result = antiFraudResult,
            onDismiss = onDismissAntiFraud,
        )
    }
}

@Composable
fun ReplyAntiFraudDialog(
    result: AntiFraudResult,
    onDismiss: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    GlassDialog(
        title = "评论反诈核查",
        onDismiss = onDismiss,
        actions = {
            GlassButton(text = "知道了", onClick = onDismiss)
        },
    ) {
        Text(
            text = result.conclusion,
            style = TextStyles.bodyCompact,
            color = colors.text,
        )
        Text(
            text = "匿名可见：" + when (result.visibleAnonymously) {
                true -> "是"
                false -> "否"
                null -> "未核查（无匿名角色）"
            } + " · 登录可见：" + when (result.visibleLoggedIn) {
                true -> "是"
                false -> "否"
                null -> "未核查"
            },
            style = TextStyles.caption,
            color = colors.textSecondary,
        )
        if (result.shadowBanned) {
            Text(
                text = "疑似仅自己可见（shadow ban），可前往安全中心申诉。",
                style = TextStyles.caption,
                color = colors.warning,
            )
        }
    }
}

@Composable
fun ReplyConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    GlassConfirmDialog(
        title = title,
        message = message,
        confirmText = confirmLabel,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

@Composable
fun ReplyTranslationNoticeDialog(
    message: String,
    onDismiss: () -> Unit,
) {
    GlassDialog(
        title = "评论翻译提示",
        onDismiss = onDismiss,
        actions = {
            GlassButton(text = "知道了", onClick = onDismiss)
        },
    ) {
        Text(
            text = message.ifBlank { "当前无法获取评论翻译，请稍后重试。" },
            style = TextStyles.bodyCompact,
            color = ExtendedTheme.colors.text,
        )
    }
}

/**
 * Reusable report dialog for a comment. The caller handles the write with WriteOutcome and shows
 * Rejected/Uncertain feedback; the dialog only collects reason/description/block preference.
 */
@Composable
fun ReplyReportDialog(
    onDismiss: () -> Unit,
    onSubmit: (reasonType: Int, reasonDesc: String?, banUid: Boolean) -> Unit,
) {
    val colors = ExtendedTheme.colors
    var selectedReason by remember { mutableStateOf(CommentReportReasons.first().id) }
    var description by remember { mutableStateOf("") }
    var banUid by remember { mutableStateOf(true) }
    val needsDescription = selectedReason == 0 || selectedReason == 22
    GlassDialog(
        title = "举报评论",
        onDismiss = onDismiss,
        actions = {
            GlassButton(
                text = "取消",
                onClick = onDismiss,
                prominent = false,
            )
            GlassButton(
                text = "提交举报",
                enabled = !needsDescription || description.isNotBlank(),
                onClick = {
                    onSubmit(
                        selectedReason,
                        description.trim().takeIf { it.isNotEmpty() },
                        banUid,
                    )
                },
            )
        },
    ) {
        CommentReportReasons.forEach { reason ->
            val selected = selectedReason == reason.id
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .clickable { selectedReason = reason.id },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                RadioButton(selected = selected, onClick = null)
                Text(
                    text = reason.label,
                    style = TextStyles.bodyCompact,
                    color = colors.text,
                )
            }
        }
        GlassTextField(
            value = description,
            onValueChange = { description = it.take(200) },
            placeholder = if (needsDescription) {
                "补充说明（必填，200 字以内）"
            } else {
                "补充说明（可选，200 字以内）"
            },
            singleLine = false,
            maxLines = 4,
            minHeight = 64.dp,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .clickable { banUid = !banUid },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlassCheckbox(checked = banUid, onCheckedChange = null)
            Text(
                text = "同时拉黑该用户",
                style = TextStyles.bodyCompact,
                color = colors.text,
            )
        }
    }
}
