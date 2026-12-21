package com.wallhub.android.core.designsystem

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight

/**
 * 统一页签栏外观规则（与壁纸详情页页签一致）：
 * 主式页签行、容器色取页面背景色、选中态取主题主色、
 * 分隔线跟随风格的 showTabDivider、页签文字未选中 Medium 选中 SemiBold、关闭涟漪。
 */
@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun WallHubTabBar(
    selectedTabIndex: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val style = wallHubStyle()
    PrimaryTabRow(
        selectedTabIndex = selectedTabIndex,
        modifier = modifier,
        containerColor = style.surfaces.page,
        contentColor = MaterialTheme.colorScheme.primary,
        divider = { if (style.dividers.showTabDivider) WallHubHorizontalDivider(variant = WallHubDividerVariant.Subtle) },
    ) {
        content()
    }
}

/** 页签栏规则中的单个页签：字重随选中态变化，且不带涟漪。 */
@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun WallHubTab(
    selected: Boolean,
    text: String,
    onClick: () -> Unit,
) {
    CompositionLocalProvider(LocalRippleConfiguration provides null) {
        Tab(
            selected = selected,
            onClick = onClick,
            text = {
                Text(
                    text = text,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                )
            },
        )
    }
}