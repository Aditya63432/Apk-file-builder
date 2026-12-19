package com.marketmind.ai

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Card
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val Green = Color(0xFF00B386)
val Red = Color(0xFFEB5B3C)
val Amber = Color(0xFFF2B600)
val Blue = Color(0xFF4C8DF6)

fun String.num(): Double? = replace(",", "").trim().toDoubleOrNull()
fun money(v: Double) = "₹%,.2f".format(v)
fun pnlColor(v: Double) = if (v >= 0) Green else Red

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
fun SectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            content()
        }
    }
}

@Composable
fun Tag(text: String, color: Color) {
    Text(
        text, color = color, fontWeight = FontWeight.Bold, fontSize = 12.sp,
        modifier = Modifier.background(color.copy(alpha = 0.15f), RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

fun signalColor(signal: String) = when (signal) {
    "LONG BIAS" -> Green
    "SHORT BIAS" -> Red
    else -> Amber
}

@Composable
fun PriceChart(candles: List<Candle>, tech: Tech?, modifier: Modifier) {
    Canvas(modifier) {
        val data = candles.takeLast(120)
        if (data.size < 2) return@Canvas
        val closes = data.map { it.c }
        val e9 = Analysis.ema(closes, 9)
        val e21 = Analysis.ema(closes, 21)
        val extra = listOfNotNull(tech?.vwap, tech?.orbHigh, tech?.orbLow)
        val mn = (closes + extra).min()
        val mx = (closes + extra).max()
        val rng = (mx - mn).takeIf { it > 0 } ?: 1.0
        fun y(v: Double) = size.height - ((v - mn) / rng).toFloat() * size.height
        fun x(i: Int) = i / (data.size - 1f) * size.width
        fun line(series: List<Double>, color: Color, w: Float) {
            val p = Path()
            series.forEachIndexed { i, v -> if (i == 0) p.moveTo(x(i), y(v)) else p.lineTo(x(i), y(v)) }
            drawPath(p, color, style = Stroke(width = w))
        }
        val dash = PathEffect.dashPathEffect(floatArrayOf(14f, 10f))
        fun level(v: Double?, color: Color) {
            if (v != null) drawLine(color, Offset(0f, y(v)), Offset(size.width, y(v)), strokeWidth = 2f, pathEffect = dash)
        }
        level(tech?.vwap, Blue)
        level(tech?.orbHigh, Color.Gray)
        level(tech?.orbLow, Color.Gray)
        line(e21, Red.copy(alpha = 0.8f), 2f)
        line(e9, Amber, 2f)
        line(closes, Color.White, 3.5f)
    }
}
