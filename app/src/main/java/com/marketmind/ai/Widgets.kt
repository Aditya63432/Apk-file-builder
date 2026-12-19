package com.marketmind.ai

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

fun String.num(): Double? = replace(",", "").trim().toDoubleOrNull()
fun money(v: Double) = "₹%,.2f".format(v)
fun signedMoney(v: Double) = "${if (v >= 0) "+" else "-"}₹%,.2f".format(abs(v))
fun pnlColor(v: Double) = if (v >= 0) Green else Red

fun signalColor(signal: String) = when (signal) {
    "LONG BIAS" -> Green
    "SHORT BIAS" -> Red
    else -> Amber
}

@Composable
fun NumField(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.filter { ch -> ch.isDigit() || ch == '.' || ch == '-' }) },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier,
    )
}

@Composable
fun AppCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = CardDark),
        border = BorderStroke(1.dp, LineDark),
    ) {
        Column(Modifier.padding(16.dp), content = content)
    }
}

@Composable
fun SectionCard(title: String, subtitle: String? = null, content: @Composable ColumnScope.() -> Unit) {
    AppCard(Modifier.fillMaxWidth()) {
        Text(title, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        if (subtitle != null) Text(subtitle, fontSize = 12.sp, color = TextDim)
        Spacer(Modifier.height(8.dp))
        content()
    }
}

@Composable
fun Hint(text: String, color: Color = TextDim) {
    Text(text, fontSize = 11.sp, color = color, lineHeight = 15.sp)
}

@Composable
fun Pill(text: String, color: Color) {
    Text(
        text, color = color, fontWeight = FontWeight.Bold, fontSize = 12.sp,
        modifier = Modifier.background(color.copy(alpha = 0.15f), RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

@Composable
fun MetricGrid(items: List<Triple<String, String, Color>>) {
    items.chunked(2).forEach { row ->
        Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            row.forEach { (label, value, color) ->
                Column(Modifier.weight(1f)) {
                    Text(label, fontSize = 11.sp, color = TextDim)
                    Text(value, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = color)
                }
            }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

/** Gradient bar from -100 (bearish) to +100 (bullish) with a marker. */
@Composable
fun SignalMeter(score: Int, modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxWidth().height(16.dp)) {
        val h = size.height
        drawRoundRect(
            brush = Brush.horizontalGradient(listOf(Red, Amber, Green)),
            size = size,
            cornerRadius = CornerRadius(h / 2, h / 2),
        )
        val x = ((score.coerceIn(-100, 100) + 100) / 200f * size.width).coerceIn(h, size.width - h)
        drawCircle(Color.White, radius = h * 0.8f, center = Offset(x, h / 2))
        drawCircle(BgDark, radius = h * 0.35f, center = Offset(x, h / 2))
    }
}

/** Candlestick chart with volume, EMA 9/21, VWAP and optional pivot levels. */
@Composable
fun CandleChart(candles: List<Candle>, tech: Tech?, piv: Pivots?, showLevels: Boolean, modifier: Modifier) {
    Canvas(modifier) {
        val data = candles.takeLast(70)
        if (data.size < 2) return@Canvas
        val closesAll = candles.map { it.c }
        val e9 = Analysis.ema(closesAll, 9).takeLast(data.size)
        val e21 = Analysis.ema(closesAll, 21).takeLast(data.size)
        val volH = size.height * 0.15f
        val chartH = size.height - volH - 8f
        var mn = data.minOf { it.l }
        var mx = data.maxOf { it.h }
        val pad = (mx - mn) * 0.15
        val levels = ArrayList<Pair<Double, Color>>()
        tech?.vwap?.let { levels.add(it to Blue) }
        if (showLevels && piv != null) {
            levels.add(piv.pp to Color.Gray)
            levels.add(piv.r1 to Green.copy(alpha = 0.7f))
            levels.add(piv.s1 to Red.copy(alpha = 0.7f))
            levels.add(piv.prevHigh to Amber.copy(alpha = 0.7f))
            levels.add(piv.prevLow to Amber.copy(alpha = 0.7f))
        }
        val shown = levels.filter { it.first >= mn - pad && it.first <= mx + pad }
        shown.forEach { mn = minOf(mn, it.first); mx = maxOf(mx, it.first) }
        val rng = (mx - mn).takeIf { it > 0 } ?: 1.0
        fun y(v: Double) = chartH - ((v - mn) / rng).toFloat() * chartH
        val n = data.size
        val w = size.width / n
        val bodyW = w * 0.62f
        val maxVol = data.maxOf { it.v }.takeIf { it > 0 } ?: 1.0

        val dash = PathEffect.dashPathEffect(floatArrayOf(14f, 10f))
        shown.forEach { (v, col) ->
            drawLine(col, Offset(0f, y(v)), Offset(size.width, y(v)), strokeWidth = 2f, pathEffect = dash)
        }
        data.forEachIndexed { i, cd ->
            val cx = i * w + w / 2
            val col = if (cd.c >= cd.o) Green else Red
            drawLine(col, Offset(cx, y(cd.h)), Offset(cx, y(cd.l)), strokeWidth = 2f)
            val top = y(maxOf(cd.o, cd.c))
            val bot = y(minOf(cd.o, cd.c))
            drawRect(col, topLeft = Offset(cx - bodyW / 2, top), size = Size(bodyW, maxOf(bot - top, 2f)))
            if (cd.v > 0) {
                val vh = (cd.v / maxVol).toFloat() * volH
                drawRect(col.copy(alpha = 0.35f), topLeft = Offset(cx - bodyW / 2, size.height - vh), size = Size(bodyW, vh))
            }
        }
        fun line(series: List<Double>, color: Color) {
            val p = Path()
            series.forEachIndexed { i, v -> if (i == 0) p.moveTo(i * w + w / 2, y(v)) else p.lineTo(i * w + w / 2, y(v)) }
            drawPath(p, color, style = Stroke(width = 2.5f))
        }
        line(e21, Purple)
        line(e9, Amber)
        val lastY = y(data.last().c)
        drawLine(Color.White.copy(alpha = 0.5f), Offset(0f, lastY), Offset(size.width, lastY), strokeWidth = 1.5f, pathEffect = dash)
    }
}

/** Simple line chart for a series (used for the equity curve). */
@Composable
fun LineChart(values: List<Double>, modifier: Modifier) {
    Canvas(modifier) {
        if (values.size < 2) return@Canvas
        val mn = minOf(values.min(), 0.0)
        val mx = maxOf(values.max(), 0.0)
        val rng = (mx - mn).takeIf { it > 0 } ?: 1.0
        fun y(v: Double) = size.height - ((v - mn) / rng).toFloat() * size.height
        fun x(i: Int) = i / (values.size - 1f) * size.width
        drawLine(LineDark, Offset(0f, y(0.0)), Offset(size.width, y(0.0)), strokeWidth = 2f)
        val color = pnlColor(values.last())
        val p = Path()
        values.forEachIndexed { i, v -> if (i == 0) p.moveTo(x(i), y(v)) else p.lineTo(x(i), y(v)) }
        drawPath(p, color, style = Stroke(width = 4f))
        drawCircle(color, radius = 7f, center = Offset(x(values.size - 1), y(values.last())))
    }
}
