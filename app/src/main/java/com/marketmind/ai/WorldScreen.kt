package com.marketmind.ai

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Morning brief: world cues, scheduled events in the next 30 days, and the biggest-impact headlines. */
@Composable
fun WorldPane(state: UiState) {
    var morning by remember { mutableStateOf<Morning?>(null) }
    var loading by remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(tick) {
        loading = true
        morning = try { GlobalCues.fetch() } catch (e: Exception) { null }
        loading = false
    }
    val today = remember { LocalDate.now(IST) }
    val events = remember(today) { Events.between(today, today.plusDays(30)) }
    val fmt = remember { DateTimeFormatter.ofPattern("EEE d MMM") }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            SectionCard("World market cues", "Overnight and Asian markets, oil, dollar, rupee and fear gauge") {
                val m = morning
                if (m == null) Text(if (loading) "Loading..." else "Could not load world data. Check internet and tap Refresh.", fontSize = 13.sp, color = TextDim)
                else {
                    val c = when { m.score >= 1 -> Green; m.score <= -1 -> Red; else -> Amber }
                    Pill(m.headline, c)
                    m.cues.forEach { q ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(q.name, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                Text(q.note, fontSize = 11.sp, color = TextDim)
                            }
                            Text("%.2f".format(q.price), fontSize = 13.sp)
                            Spacer(Modifier.width(8.dp))
                            Text("%+.2f%%".format(q.changePct), fontSize = 13.sp, color = if (q.changePct >= 0) Green else Red)
                        }
                    }
                    Hint("From a free public feed. It can be delayed. It is a mood guide, not a prediction.")
                }
                TextButton(onClick = { tick++ }) { Text(if (loading) "Loading..." else "Refresh") }
            }
        }
        item {
            SectionCard("Coming up (next 30 days)", "The app also sends a notification for big events") {
                Hint("Dates marked ~ are rule-based estimates (exchange holidays can shift expiry). Verify on the official sites before relying on them. RBI policy dates are not included yet.")
            }
        }
        items(events) { e ->
            val c = when (e.level) { 3 -> Red; 2 -> Amber; else -> TextDim }
            AppCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill((if (e.approx) "~" else "") + e.date.format(fmt), c)
                    Text(e.title, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
                Spacer(Modifier.height(4.dp))
                Text(e.detail, fontSize = 12.sp, color = TextDim)
            }
        }
        item {
            val big = state.news.filter { it.severity >= 2 }.take(6)
            SectionCard("World news that can move India", "Highest-impact headlines. Full list is in the News tab") {
                if (big.isEmpty()) Text("No high-impact headlines right now.", fontSize = 13.sp, color = TextDim)
                big.forEach { n ->
                    Text(n.title, fontSize = 13.sp)
                    Text(n.impact, fontSize = 11.sp, color = Amber)
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
    }
}
