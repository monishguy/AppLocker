package com.monish.applocker.ui.settings.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.monish.applocker.core.disguise.DisguisePresets
import com.monish.applocker.core.model.DisguisePreset
import com.monish.applocker.ui.components.AppIcon

/**
 * 桌面伪装选项行：左侧图标 + 标题（NONE 带「默认：应用锁」副标题）+ 右侧单选按钮。
 *
 * 注意：NONE 的 `iconRes` 指向 adaptive-icon 类型的 mipmap（`painterResource` 只支持
 * VectorDrawable/位图），因此 NONE 改用异步加载真实桌面图标的 [AppIcon]，避免运行时崩溃。
 */
@Composable
fun DisguisePresetRow(
    preset: DisguisePreset,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 64.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (preset == DisguisePreset.NONE) {
            AppIcon(
                packageName = context.packageName,
                label = DisguisePresets.label(preset),
                size = 32.dp,
                corner = 8.dp,
            )
        } else {
            Image(
                painter = painterResource(id = DisguisePresets.iconRes(preset)),
                contentDescription = null,
                modifier = Modifier
                    .size(32.dp)
                    .clip(MaterialTheme.shapes.small),
                contentScale = ContentScale.Crop,
            )
        }
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = DisguisePresets.label(preset),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (preset == DisguisePreset.NONE) {
                Text(
                    text = "默认：应用锁",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        RadioButton(selected = selected, onClick = null)
    }
}
