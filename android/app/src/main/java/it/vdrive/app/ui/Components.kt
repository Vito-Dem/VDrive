package it.vdrive.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import it.vdrive.app.ui.theme.MetricNumber
import it.vdrive.app.ui.theme.VDriveColors

@Composable
fun ScreenColumn(
    title: String,
    onBack: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Indietro")
                }
            }
            Text(title, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
            SampleBadge()
        }
        content()
    }
}

@Composable
fun SampleBadge() {
    Text(
        text = "Dati di esempio",
        style = MaterialTheme.typography.labelMedium,
        color = VDriveColors.Warning,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(VDriveColors.SurfaceHigh)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

@Composable
fun VCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = VDriveColors.Surface),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}

@Composable
fun RowScope.MetricTile(label: String, value: String, unit: String) {
    VCard(modifier = Modifier.weight(1f)) {
        Metric(label, value, unit)
    }
}

@Composable
fun Metric(label: String, value: String, unit: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = VDriveColors.TextSecondary)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = MetricNumber)
            Spacer(Modifier.size(4.dp))
            Text(
                unit,
                style = MaterialTheme.typography.labelMedium,
                color = VDriveColors.TextSecondary,
                modifier = Modifier.padding(bottom = 3.dp),
            )
        }
    }
}

@Composable
fun StatusDot(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.size(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = VDriveColors.TextSecondary)
    }
}

@Composable
fun LineChart(values: List<Float>, modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxWidth().height(140.dp)) {
        if (values.size < 2) return@Canvas
        val maximum = (values.maxOrNull() ?: 1f).coerceAtLeast(1f)
        val step = size.width / (values.size - 1)
        val path = Path()
        values.forEachIndexed { index, value ->
            val x = index * step
            val y = size.height - value / maximum * size.height * 0.92f
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(
            path = path,
            color = VDriveColors.RedText,
            style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
fun BarChart(entries: List<Pair<String, Float>>) {
    val maximum = (entries.maxOfOrNull { it.second } ?: 1f).coerceAtLeast(0.1f)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        entries.forEach { (label, value) ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("%.1f".format(value), style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.height(4.dp))
                Canvas(Modifier.fillMaxWidth().height(110.dp)) {
                    val barHeight = size.height * value / maximum
                    drawRoundRect(
                        color = VDriveColors.Red,
                        topLeft = Offset(0f, size.height - barHeight),
                        size = Size(size.width, barHeight),
                        cornerRadius = CornerRadius(6.dp.toPx()),
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(label, style = MaterialTheme.typography.labelMedium, color = VDriveColors.TextSecondary)
            }
        }
    }
}

/** Anteprima del percorso. La mappa OpenStreetMap vera arriva con la fase 4. */
@Composable
fun RouteSketch(points: List<Offset>, modifier: Modifier = Modifier) {
    Canvas(
        modifier
            .fillMaxWidth()
            .height(190.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(VDriveColors.SurfaceHigh),
    ) {
        if (points.size < 2) return@Canvas
        val path = Path()
        points.forEachIndexed { index, point ->
            val x = point.x * size.width
            val y = point.y * size.height
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(
            path = path,
            color = VDriveColors.RedText,
            style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        val start = points.first()
        val end = points.last()
        drawCircle(VDriveColors.Good, 6.dp.toPx(), Offset(start.x * size.width, start.y * size.height))
        drawCircle(Color.White, 6.dp.toPx(), Offset(end.x * size.width, end.y * size.height))
    }
}
