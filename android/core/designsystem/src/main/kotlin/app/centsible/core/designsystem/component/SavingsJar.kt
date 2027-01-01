package app.centsible.core.designsystem.component

import app.centsible.core.designsystem.R
import android.media.AudioAttributes
import android.media.SoundPool
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.*
import androidx.compose.ui.unit.Dp
import kotlin.math.*

// No target or cap. Scale coins gently so small deposits still show up.
fun jarFill(amount: app.centsible.core.model.Money): Float {
    val cents = amount.minor.coerceAtLeast(0).toFloat()
    return (cents / (cents + 10000f)).coerceAtMost(.97f)
}

val jarColors = listOf(Color(0xFFF77539), Color(0xFF20AF94), Color(0xFF8581E5), Color(0xFF389EDD))

@Composable
fun JarFeedback(receipt: Any?, sound: Boolean) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val pool = remember { SoundPool.Builder().setMaxStreams(1).setAudioAttributes(
        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).build() }
    val coin = remember { pool.load(context, R.raw.jar_coin, 1) }
    DisposableEffect(pool) { onDispose { pool.release() } }
    var previous by remember { mutableStateOf(receipt) }
    LaunchedEffect(receipt) {
        if (receipt != null && previous != receipt) {
            kotlinx.coroutines.delay(285)
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            if (sound) pool.play(coin, .45f, .45f, 1, 0, 1f)
        }
        previous = receipt
    }
}

@Composable
fun SavingsJar(progress: Float, side: Dp, tint: Color, receipt: Any? = null, celebrate: Boolean = false, outgoing: Boolean = false) {
    val drop = remember { Animatable(1f) }
    var previous by remember { mutableStateOf(receipt) }
    LaunchedEffect(receipt) {
        if (receipt != null && previous != receipt) {
            drop.snapTo(0f)
            drop.animateTo(1f, tween(720, easing = LinearEasing))
        }
        previous = receipt
    }
    Canvas(Modifier.size(side)) {
        drawJar(progress, tint, drop.value, celebrate, outgoing)
    }
}

fun jarBitmap(progress: Float, tint: Color, pixels: Int): android.graphics.Bitmap {
    val image = ImageBitmap(pixels, pixels)
    CanvasDrawScope().draw(androidx.compose.ui.unit.Density(1f), androidx.compose.ui.unit.LayoutDirection.Ltr,
        Canvas(image), Size(pixels.toFloat(), pixels.toFloat())) {
        drawJar(progress, tint, 1f, false, false)
    }
    return image.asAndroidBitmap()
}

private fun DrawScope.drawJar(progress: Float, tint: Color, t: Float, celebrate: Boolean, outgoing: Boolean) {
    scale(size.width / 200f, pivot = Offset.Zero) {
        val full = progress >= 1f
        val glass = if (full) Color(0xFF23B67A) else tint
        drawOval(glass.copy(alpha = .18f), Offset(22f, 179f), Size(156f, 11f))
        val jar = Path().apply {
            moveTo(48f, 24f); lineTo(48f, 36f)
            quadraticTo(23f, 44f, 23f, 67f)
            lineTo(23f, 160f); quadraticTo(23f, 184f, 48f, 184f)
            lineTo(152f, 184f); quadraticTo(177f, 184f, 177f, 160f)
            lineTo(177f, 67f); quadraticTo(177f, 44f, 152f, 36f)
            lineTo(152f, 24f); close()
        }
        if (full) drawCircle(Brush.radialGradient(listOf(glass.copy(alpha=.28f), Color.Transparent), Offset(100f,100f),100f),100f, Offset(100f,100f))
        drawPath(jar, Brush.horizontalGradient(listOf(glass.copy(alpha=.34f),glass.copy(alpha=.06f),glass.copy(alpha=.17f)),23f,177f))
        val count = ceil(progress.coerceIn(0f,1f)*42).toInt()
        fun coin(x: Float, y: Float) {
            val center = Offset(x,y)
            drawCircle(Color(0xFFB76A18),12f,center + Offset(0f,1.5f))
            drawCircle(Brush.linearGradient(listOf(Color(0xFFFFEB96), Color(0xFFF99B28)),center - Offset(6f,9f),center + Offset(5f,10f)),11.6f,center)
            drawCircle(Color(0xFFCF7D21),8.3f,center,style=Stroke(1.1f))
            rotate(45f,center) { drawRoundRect(Color(0xFFE58A20),center-Offset(3f,3f),Size(6f,6f),CornerRadius(1f)) }
        }
        repeat(count) { i ->
            val row = i / 6
            val x = 38f + listOf(2,3,1,4,0,5)[i%6]*24f + (row%2)*4f
            val y = 168f - row*19.8f + sin(i*5f)*1.5f
            val falling = !outgoing && i == count-1 && t < 1f
            val f = (t/.42f).coerceAtMost(1f)
            val bounce = if (t>.42f) abs(sin((t-.42f)*16f))*24f*(1f-t).pow(2) else 0f
            if (falling) coin(100f+(x-100f)*f, 11f+(y-11f)*f*f-bounce) else coin(x,y)
        }
        if (outgoing && t < 1f) {
            val lift = (t / .72f).coerceAtMost(1f)
            val y = 168f - count / 6 * 19.8f
            if (lift < 1f) coin(100f + 35f * sin(lift * 3.14f), y + (10f - y) * lift * lift)
        }
        drawPath(jar,glass.copy(alpha=.74f),style=Stroke(3f))
        drawRoundRect(glass,Offset(40f,13f),Size(120f,16f),CornerRadius(7f))
        drawLine(Color.White.copy(alpha=.65f),Offset(50f,18f),Offset(145f,18f),3f,StrokeCap.Round)
        drawLine(Color.White.copy(alpha=.55f),Offset(33f,68f),Offset(33f,143f),6f,StrokeCap.Round)
        repeat(3) { drawLine(glass,Offset(161f,82f+it*32),Offset(176f,82f+it*32),3f) }
        if (celebrate && t<1f) repeat(22) { i ->
            val a = i*2.4f
            drawCircle(jarColors[i%4].copy(alpha=1f-t),4f,Offset(100+cos(a)*100*t,95+sin(a)*90*t-120*t*(1-t)))
        }
    }
}
