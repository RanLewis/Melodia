package com.lin0721.linmusic.desktop.ui.listendata

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lin0721.linmusic.core.i18n.S
import com.lin0721.linmusic.desktop.ui.artist.TabBar
import com.lin0721.linmusic.desktop.ui.components.Cover
import com.lin0721.linmusic.desktop.ui.theme.DesktopColors
import com.lin0721.linmusic.feature.listendata.domain.DayDuration
import com.lin0721.linmusic.feature.listendata.domain.YearStat
import com.lin0721.linmusic.feature.listendata.domain.toHoursText

private val ContentPadding = 24.dp

// 桌面端听歌数据页：上半部为 listing stats（播放次数/时长/天数概览），下半部为 listing chart（每日、时段、小时、星期、平台分布与排行）
@Composable
fun DesktopListenDataPage(
    viewModel: DesktopListenDataViewModel,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsState()
    val ld = S.social.listenData
    Column(modifier.fillMaxSize()) {
        Text(
            ld.title,
            color = DesktopColors.TextPrimary,
            fontSize = 32.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = ContentPadding, end = ContentPadding, top = 24.dp, bottom = 12.dp)
        )
        TabBar(
            tabs = DesktopListenTab.entries,
            selected = state.selectedTab,
            label = { it.label(ld) },
            onSelect = viewModel::selectTab,
            modifier = Modifier.padding(horizontal = ContentPadding, vertical = 4.dp)
        )
        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            when (val content = state.content) {
                DesktopListenContent.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = DesktopColors.Accent)
                }

                is DesktopListenContent.Error -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(content.message, color = DesktopColors.TextGray)
                        TextButton(onClick = viewModel::retry) {
                            Text(S.common.retry, color = DesktopColors.TextPrimary)
                        }
                    }
                }

                is DesktopListenContent.Today -> TodayContent(content, viewModel)
                is DesktopListenContent.Period -> PeriodContent(content, state.totalSeconds, state.selectedTab, viewModel)
                is DesktopListenContent.Year -> YearContent(content)
            }
        }
    }
}

@Composable
private fun TodayContent(content: DesktopListenContent.Today, viewModel: DesktopListenDataViewModel) {
    val ld = S.social.listenData
    if (content.songs.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(ld.todayEmptyTitle, color = DesktopColors.TextGray, fontSize = 14.sp)
        }
        return
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = ContentPadding, vertical = 8.dp)
    ) {
        SectionHeader(ld.todayPlayLabel, ld.songCount(content.songs.size))
        content.songs.forEachIndexed { index, song ->
            SongLine(
                index = index,
                name = song.name,
                artist = song.artistName,
                coverUrl = song.coverUrl,
                trailing = null,
                onClick = { viewModel.playTodayAt(index) }
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun PeriodContent(
    content: DesktopListenContent.Period,
    totalSeconds: Long,
    selectedTab: DesktopListenTab,
    viewModel: DesktopListenDataViewModel
) {
    val ld = S.social.listenData
    val report = content.report
    val rank = content.rank
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = ContentPadding, vertical = 8.dp)
    ) {
        if (report != null) {
            // listing stats：周期分钟数 + 播放次数/周期时长/听歌天数概览
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    report.playMinutes.toString(),
                    color = DesktopColors.TextPrimary,
                    fontSize = 44.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    ld.unitMinutes,
                    color = DesktopColors.TextGray,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(start = 6.dp, bottom = 8.dp)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                StatCard(
                    ld.totalPlaysLabel,
                    report.totalPlays.toString(),
                    ld.unitTimes,
                    Modifier.weight(1f)
                )
                StatCard(
                    ld.periodDurationLabel,
                    toHoursText(report.totalDurationSeconds.takeIf { it > 0L } ?: totalSeconds),
                    ld.unitHours,
                    Modifier.weight(1f)
                )
                StatCard(
                    ld.listenDaysLabel,
                    report.listenDays.toString(),
                    ld.unitDays,
                    Modifier.weight(1f)
                )
            }

            if (report.highlights.isNotEmpty()) {
                SectionHeader(ld.periodHighlightsTitle(selectedTab.label(ld)))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    report.highlights.take(3).forEach { highlight ->
                        Row(
                            Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                                .background(DesktopColors.Surface)
                                .clickable { viewModel.playHighlight(highlight.songId) }
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Cover(highlight.coverUrl, 40.dp)
                            Column(Modifier.padding(start = 10.dp)) {
                                Text(
                                    highlight.songName,
                                    color = DesktopColors.TextPrimary,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    highlight.valueText,
                                    color = DesktopColors.TextGray,
                                    fontSize = 11.sp,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            if (report.dailyDurations.isNotEmpty()) {
                DailyBarsSection(ld.dailyDurationTitle, report.dailyDurations)
            }
            DistributionBarsSection(
                ld.timePreferenceTitle,
                report.timePeriods.map {
                    DistributionBarRow(it.label, it.minutes, ld.shortMinutes(it.minutes))
                }
            )
            DistributionBarsSection(
                ld.hourlyDistributionTitle,
                report.hourlyDistribution.map {
                    DistributionBarRow(it.label, it.playCount, ld.playCountText(it.playCount))
                }
            )
            DistributionBarsSection(
                ld.weekdayDistributionTitle,
                report.dayOfWeekDistribution.map {
                    DistributionBarRow(it.label, it.playCount, ld.playCountText(it.playCount))
                }
            )
            DistributionBarsSection(
                ld.platformDistributionTitle,
                report.platformDistribution.map {
                    DistributionBarRow(it.label, it.playCount, ld.playCountText(it.playCount))
                }
            )
        }

        if (rank != null && rank.songs.isNotEmpty()) {
            SectionHeader(ld.mostPlayedTitle, ld.totalSongCount(rank.totalCount))
            rank.songs.forEachIndexed { index, song ->
                SongLine(
                    index = index,
                    name = song.name,
                    artist = song.artistName,
                    coverUrl = song.coverUrl,
                    trailing = ld.playCountText(song.playCount),
                    onClick = { viewModel.playRankAt(index) }
                )
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun YearContent(content: DesktopListenContent.Year) {
    val ld = S.social.listenData
    if (content.stats.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(ld.yearEmptyTitle, color = DesktopColors.TextGray, fontSize = 14.sp)
        }
        return
    }
    val maxDuration = content.stats.maxOf { it.durationSeconds }.coerceAtLeast(1L)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = ContentPadding, vertical = 8.dp)
    ) {
        SectionHeader(ld.yearlyStatsTitle)
        content.stats.forEach { stat: YearStat ->
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        stat.year.toString(),
                        color = DesktopColors.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        ld.yearStatSummary(stat.playCount, toHoursText(stat.durationSeconds)),
                        color = DesktopColors.TextGray,
                        fontSize = 12.sp
                    )
                }
                Spacer(Modifier.height(6.dp))
                Box(
                    Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))
                        .background(DesktopColors.Surface)
                ) {
                    Box(
                        Modifier.fillMaxWidth(
                            (stat.durationSeconds.toFloat() / maxDuration).coerceIn(0f, 1f)
                        ).fillMaxHeight().clip(RoundedCornerShape(4.dp))
                            .background(DesktopColors.Accent)
                    )
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun SectionHeader(title: String, trailing: String? = null) {
    Row(
        Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 10.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(title, color = DesktopColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        if (!trailing.isNullOrBlank()) {
            Text(trailing, color = DesktopColors.TextGray, fontSize = 12.sp)
        }
    }
}

@Composable
private fun StatCard(label: String, value: String, unit: String, modifier: Modifier = Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(8.dp)).background(DesktopColors.Surface)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Text(label, color = DesktopColors.TextGray, fontSize = 12.sp)
        Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(top = 4.dp)) {
            Text(value, color = DesktopColors.TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(4.dp))
            Text(
                unit,
                color = DesktopColors.TextGray,
                fontSize = 12.sp,
                modifier = Modifier.padding(bottom = 3.dp)
            )
        }
    }
}

@Composable
private fun DailyBarsSection(title: String, days: List<DayDuration>) {
    if (days.isEmpty()) return
    val maxMinutes = days.maxOf { it.minutes }.coerceAtLeast(1)
    SectionHeader(title)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(if (days.size > 10) 2.dp else 6.dp)
    ) {
        days.forEach { day ->
            val ratio = if (day.minutes <= 0) 0f
            else (day.minutes.toFloat() / maxMinutes).coerceIn(0.04f, 1f)
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.height(14.dp), contentAlignment = Alignment.BottomCenter) {
                    if (day.minutes > 0) {
                        Text(day.minutes.toString(), color = DesktopColors.TextGray, fontSize = 10.sp, maxLines = 1)
                    }
                }
                Box(Modifier.height(96.dp).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                    Box(
                        Modifier.fillMaxWidth(0.72f).fillMaxHeight(ratio)
                            .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                            .background(
                                if (day.minutes == maxMinutes) DesktopColors.Accent
                                else DesktopColors.Accent.copy(alpha = 0.55f)
                            )
                    )
                }
                Box(Modifier.height(18.dp).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    Text(
                        day.label,
                        color = DesktopColors.TextGray,
                        fontSize = 10.sp,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

private data class DistributionBarRow(val label: String, val value: Int, val trailing: String)

@Composable
private fun DistributionBarsSection(title: String, rows: List<DistributionBarRow>) {
    if (rows.isEmpty()) return
    val maxValue = rows.maxOf { it.value }.coerceAtLeast(1)
    SectionHeader(title)
    rows.forEach { row ->
        Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                row.label,
                color = DesktopColors.TextGray,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.width(72.dp)
            )
            Box(
                Modifier.weight(1f).height(10.dp).clip(RoundedCornerShape(3.dp))
                    .background(DesktopColors.Surface)
            ) {
                if (row.value > 0) {
                    Box(
                        Modifier.fillMaxWidth((row.value.toFloat() / maxValue).coerceIn(0f, 1f))
                            .fillMaxHeight().clip(RoundedCornerShape(3.dp))
                            .background(DesktopColors.Accent.copy(alpha = 0.8f))
                    )
                }
            }
            Text(
                row.trailing,
                color = DesktopColors.TextGray,
                fontSize = 11.sp,
                maxLines = 1,
                textAlign = TextAlign.End,
                modifier = Modifier.width(72.dp)
            )
        }
    }
}

@Composable
private fun SongLine(
    index: Int,
    name: String,
    artist: String,
    coverUrl: String,
    trailing: String?,
    onClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "${index + 1}",
            color = DesktopColors.TextGray,
            fontSize = 13.sp,
            textAlign = TextAlign.End,
            modifier = Modifier.width(32.dp)
        )
        Cover(coverUrl, 40.dp, modifier = Modifier.padding(start = 12.dp))
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(
                name,
                color = DesktopColors.TextPrimary,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                artist,
                color = DesktopColors.TextGray,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (!trailing.isNullOrBlank()) {
            Text(
                trailing,
                color = DesktopColors.TextGray,
                fontSize = 12.sp,
                maxLines = 1,
                textAlign = TextAlign.End,
                modifier = Modifier.width(72.dp)
            )
        }
    }
}
