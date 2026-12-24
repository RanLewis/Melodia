package com.lin0721.linmusic.feature.home.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import com.lin0721.linmusic.core.ui.theme.LocalMelodiaOrientationClass
import com.lin0721.linmusic.core.ui.theme.LocalMelodiaWindowSizeClass
import com.lin0721.linmusic.core.ui.theme.MelodiaOrientationClass
import com.lin0721.linmusic.core.ui.theme.MelodiaWindowSizeClass
import com.lin0721.linmusic.feature.home.domain.HomeSectionCard

// 首页多维网格（Spotify 风格）：标题 + 铺满宽度的等宽卡片网格。
// 与货架一样用 FlowRow 而非 LazyVerticalGrid：嵌进外层 LazyColumn 会因无界高度约束崩溃。
private const val GRID_COLUMNS_COMPACT = 2
private const val GRID_COLUMNS_EXPANDED_PORTRAIT = 4
private const val GRID_COLUMNS_EXPANDED_LANDSCAPE = 6
private val GridRowGap = 16.dp

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeCardGridSection(
    title: String,
    cards: List<HomeSectionCard>,
    gridKey: String,
    onCardClick: (HomeSectionCard) -> Unit,
    onCardPlay: (HomeSectionCard) -> Unit,
    onCardPlayNext: (HomeSectionCard) -> Unit,
    modifier: Modifier = Modifier
) {
    if (cards.isEmpty()) return
    val windowSizeClass = LocalMelodiaWindowSizeClass.current
    val orientationClass = LocalMelodiaOrientationClass.current
    val columns = when {
        windowSizeClass == MelodiaWindowSizeClass.Expanded && orientationClass == MelodiaOrientationClass.Landscape ->
            GRID_COLUMNS_EXPANDED_LANDSCAPE
        windowSizeClass == MelodiaWindowSizeClass.Expanded -> GRID_COLUMNS_EXPANDED_PORTRAIT
        else -> GRID_COLUMNS_COMPACT
    }
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = HomeSectionSpacing)
    ) {
        val cardWidth = ((maxWidth - HomeEdgePadding * 2 - HomeCardGap * (columns - 1)) / columns)
            .coerceAtLeast(MinCardWidth)
        Column(modifier = Modifier.fillMaxWidth()) {
            if (title.isNotBlank()) {
                HomeSectionTitle(
                    text = title,
                    modifier = Modifier.padding(horizontal = HomeEdgePadding)
                )
            }
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = HomeEdgePadding),
                horizontalArrangement = Arrangement.spacedBy(HomeCardGap),
                verticalArrangement = Arrangement.spacedBy(GridRowGap),
                maxItemsInEachRow = columns
            ) {
                cards.forEachIndexed { index, card ->
                    key("${gridKey}_${card.kind}_${card.entityId}_$index") {
                        HomeShelfCard(
                            card = card,
                            rank = null,
                            modifier = Modifier.width(cardWidth),
                            onClick = { onCardClick(card) },
                            onPlay = { onCardPlay(card) },
                            onPlayNext = { onCardPlayNext(card) }
                        )
                    }
                }
            }
        }
    }
}
