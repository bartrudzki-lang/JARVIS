package org.stypox.dicio.ui.home

import android.content.Context
import android.os.BatteryManager
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

private val Cyan = Color(0xFF55DFFF)
private val DeepBlack = Color(0xFF020912)

internal val JarvisColorScheme = darkColorScheme(
    primary = Cyan,
    onPrimary = DeepBlack,
    primaryContainer = Color(0xFF103746),
    onPrimaryContainer = Color(0xFFB5F5FF),
    background = DeepBlack,
    onBackground = Color(0xFFC5F5FF),
    surface = Color(0xFF071520),
    onSurface = Color(0xFFC5F5FF),
    surfaceVariant = Color(0xFF102632),
    onSurfaceVariant = Color(0xFF8AC9DA),
    secondary = Color(0xFF3EBBD9),
    onSecondary = Color(0xFF020912),
    secondaryContainer = Color(0xFF0A2433),
    onSecondaryContainer = Color(0xFFB5F5FF),
    tertiary = Color(0xFF55DFFF),
    onTertiary = Color(0xFF020912),
    tertiaryContainer = Color(0xFF0D2938),
    onTertiaryContainer = Color(0xFFB5F5FF),
    surfaceContainerLowest = Color(0xFF020912),
    surfaceContainerLow = Color(0xFF06131E),
    surfaceContainer = Color(0xFF091D2A),
    surfaceContainerHigh = Color(0xFF0D2938),
    surfaceContainerHighest = Color(0xFF123747),
    outline = Color(0xFF23708B),
    outlineVariant = Color(0xFF16475D),
    inverseSurface = Color(0xFFB5F5FF),
    inverseOnSurface = Color(0xFF020912),
    inversePrimary = Color(0xFF00566E)
)

@Composable
fun JarvisHud(modifier: Modifier = Modifier) {
    val context = LocalContext.current

    var clock by remember { mutableStateOf("") }
    var date by remember { mutableStateOf("") }
    var battery by remember { mutableIntStateOf(-1) }

    LaunchedEffect(context) {
        val manager = context.getSystemService(
            Context.BATTERY_SERVICE
        ) as? BatteryManager

        val timeFormat = SimpleDateFormat(
            "HH:mm:ss", Locale.getDefault()
        )

        val dateFormat = SimpleDateFormat(
            "dd.MM.yyyy", Locale.getDefault()
        )

        while (true) {
            val now = Date()
            clock = timeFormat.format(now)
            date = dateFormat.format(now)

            battery = manager?.getIntProperty(
                BatteryManager.BATTERY_PROPERTY_CAPACITY
            ) ?: -1

            delay(1000)
        }
    }

    val transition = rememberInfiniteTransition(
        label = "Jarvis reactor"
    )

    val rotation by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = 18000,
                easing = LinearEasing
            ),
            repeatMode = RepeatMode.Restart
        ),
        label = "Rotation"
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(DeepBlack)
            .padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    "CZAS SYSTEMOWY",
                    color = Cyan,
                    fontSize = 10.sp
                )
                Text(
                    clock,
                    color = Color.White,
                    fontSize = 25.sp
                )
                Text(date, color = Cyan, fontSize = 12.sp)
            }

            Column(
                horizontalAlignment = Alignment.End
            ) {
                Text(
                    "ZASILANIE",
                    color = Cyan,
                    fontSize = 10.sp
                )
                Text(
                    if (battery in 0..100)
                        "$battery%" else "N/D",
                    color = Color.White,
                    fontSize = 25.sp
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        Canvas(
            modifier = Modifier.size(190.dp)
        ) {
            val r = size.minDimension / 2f
            val c = center

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Cyan.copy(alpha = 0.35f),
                        Color.Transparent
                    ),
                    center = c,
                    radius = r
                ),
                radius = r
            )

            for (factor in listOf(
                0.96f, 0.88f, 0.72f, 0.55f, 0.34f
            )) {
                drawCircle(
                    color = Cyan.copy(alpha = 0.45f),
                    radius = r * factor,
                    style = Stroke(width = 1.5.dp.toPx())
                )
            }

            for (i in 0 until 60) {
                val angle = i * Math.PI / 30.0
                val outer = r * 0.96f
                val inner = r *
                    if (i % 5 == 0) 0.87f else 0.92f

                drawLine(
                    color = Cyan.copy(alpha = 0.65f),
                    start = Offset(
                        c.x + cos(angle).toFloat() * inner,
                        c.y + sin(angle).toFloat() * inner
                    ),
                    end = Offset(
                        c.x + cos(angle).toFloat() * outer,
                        c.y + sin(angle).toFloat() * outer
                    ),
                    strokeWidth = 1.dp.toPx()
                )
            }

            for (i in 0 until 6) {
                val radius = r * 0.78f

                drawArc(
                    color = Cyan,
                    startAngle = rotation + i * 60f,
                    sweepAngle = 38f,
                    useCenter = false,
                    topLeft = Offset(
                        c.x - radius, c.y - radius
                    ),
                    size = Size(
                        radius * 2, radius * 2
                    ),
                    style = Stroke(width = 4.dp.toPx())
                )
            }

            for (i in 0 until 4) {
                val radius = r * 0.59f

                drawArc(
                    color = Color(0xFFB5F5FF),
                    startAngle = -rotation + i * 90f,
                    sweepAngle = 54f,
                    useCenter = false,
                    topLeft = Offset(
                        c.x - radius, c.y - radius
                    ),
                    size = Size(
                        radius * 2, radius * 2
                    ),
                    style = Stroke(width = 3.dp.toPx())
                )
            }

            drawCircle(
                color = Cyan,
                radius = r * 0.21f,
                style = Stroke(width = 3.dp.toPx())
            )

            drawCircle(
                color = Color(0xFFC5FAFF),
                radius = r * 0.13f
            )
        }

        Text(
            text = "J.A.R.V.I.S.",
            color = Cyan,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 5.sp
        )

                Text(
            text = "PERSONAL AI INTERFACE",
            color = Cyan.copy(alpha = 0.6f),
            fontSize = 9.sp,
            letterSpacing = 2.sp
        )

        Spacer(Modifier.height(12.dp))

                JarvisSystemMonitor()

        Spacer(Modifier.height(8.dp))

        JarvisNetworkMonitor()
    }
}

@Composable
private fun JarvisSystemMonitor() {

    val context = LocalContext.current

    var ramTotal by remember { mutableStateOf(0L) }
    var ramUsed by remember { mutableStateOf(0L) }

    var storageTotal by remember { mutableStateOf(0L) }
    var storageUsed by remember { mutableStateOf(0L) }

    LaunchedEffect(context) {

        val activityManager = context.getSystemService(
            Context.ACTIVITY_SERVICE
        ) as? android.app.ActivityManager

        while (true) {

            runCatching {
                val memory = android.app.ActivityManager.MemoryInfo()

                activityManager?.getMemoryInfo(memory)

                ramTotal = memory.totalMem

                ramUsed = (memory.totalMem - memory.availMem)
                    .coerceIn(0L, memory.totalMem)
            }

            runCatching {
                val storage = android.os.StatFs(
                    context.filesDir.absolutePath
                )

                storageTotal = storage.totalBytes

                storageUsed = (
                    storage.totalBytes - storage.availableBytes
                ).coerceIn(0L, storage.totalBytes)
            }

            delay(5000)
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {

        JarvisMemoryPanel(
            label = "RAM",
            used = ramUsed,
            total = ramTotal,
            modifier = Modifier.weight(1f)
        )

        JarvisMemoryPanel(
            label = "PAMIĘĆ",
            used = storageUsed,
            total = storageTotal,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun JarvisMemoryPanel(
    label: String,
    used: Long,
    total: Long,
    modifier: Modifier = Modifier
) {

    val fraction = if (total > 0L) {
        (used.toDouble() / total.toDouble())
            .toFloat().coerceIn(0f, 1f)
    } else {
        0f
    }

    val percentage = (fraction * 100).toInt()

    val gib = 1073741824.0

    val details = if (total > 0L) {
        String.format(
            Locale.getDefault(),
            "%.1f / %.1f GiB",
            used / gib,
            total / gib
        )
    } else {
        "Brak danych"
    }

    Surface(
        modifier = modifier,
        color = Color(0xFF091D2A),
        shape = androidx.compose.foundation.shape
            .RoundedCornerShape(8.dp),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            Cyan.copy(alpha = 0.35f)
        )
    ) {

        Column(
            modifier = Modifier.padding(10.dp)
        ) {

            Text(
                text = label,
                color = Cyan,
                fontSize = 10.sp
            )

            Text(
                text = if (total > 0L)
                    "$percentage%" else "N/D",
                color = Color(0xFFB5F5FF),
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )

            Spacer(Modifier.height(5.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .background(Color(0xFF123747))
            ) {

                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                        .fillMaxHeight()
                        .background(Cyan)
                )
            }

            Spacer(Modifier.height(5.dp))

            Text(
                text = details,
                color = Cyan.copy(alpha = 0.75f),
                fontSize = 10.sp
            )
        }
    }
}
@Composable
private fun JarvisNetworkMonitor() {

    val context = LocalContext.current

    var mobileLevel by remember {
        mutableIntStateOf(-1)
    }

    var wifiStatus by remember {
        mutableStateOf("N/D")
    }

    var networkType by remember {
        mutableStateOf("N/D")
    }

    LaunchedEffect(context) {

        val connectivity = context.getSystemService(
            Context.CONNECTIVITY_SERVICE
        ) as? android.net.ConnectivityManager

        val wifi = context.applicationContext.getSystemService(
            Context.WIFI_SERVICE
        ) as? android.net.wifi.WifiManager

        val telephony = context.getSystemService(
            Context.TELEPHONY_SERVICE
        ) as? android.telephony.TelephonyManager

        while (true) {

            mobileLevel = runCatching {
                if (android.os.Build.VERSION.SDK_INT >= 28) {
                    telephony?.signalStrength?.level ?: -1
                } else {
                    -1
                }
            }.getOrDefault(-1)

            val capabilities = runCatching {
    if (android.os.Build.VERSION.SDK_INT >= 23) {
        connectivity?.activeNetwork?.let {
            connectivity.getNetworkCapabilities(it)
        }
    } else {
        null
    }
}.getOrNull()

            val connectedWifi = capabilities?.hasTransport(
                android.net.NetworkCapabilities.TRANSPORT_WIFI
            ) == true

            val connectedMobile = capabilities?.hasTransport(
                android.net.NetworkCapabilities.TRANSPORT_CELLULAR
            ) == true

            val connectedVpn = capabilities?.hasTransport(
                android.net.NetworkCapabilities.TRANSPORT_VPN
            ) == true

            networkType = when {
                connectedVpn -> "VPN"
                connectedWifi -> "WIFI"
                connectedMobile -> "DANE MOBILNE"
                capabilities != null -> "INNA SIEĆ"
                else -> "BRAK POŁĄCZENIA"
            }

            wifiStatus = runCatching {
                when {
                    connectedWifi -> "POŁĄCZONE"
                    wifi?.isWifiEnabled == true -> "WŁĄCZONE"
                    wifi?.isWifiEnabled == false -> "WYŁĄCZONE"
                    else -> "N/D"
                }
            }.getOrDefault("N/D")

            delay(3000)
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {

        Surface(
            modifier = Modifier.weight(1f),
            color = Color(0xFF091D2A),
            shape = androidx.compose.foundation.shape
                .RoundedCornerShape(8.dp),
            border = androidx.compose.foundation.BorderStroke(
                1.dp,
                Cyan.copy(alpha = 0.35f)
            )
        ) {

            Column(
                modifier = Modifier.padding(10.dp)
            ) {

                Text(
                    "ZASIĘG GSM",
                    color = Cyan,
                    fontSize = 10.sp
                )

                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement =
                        Arrangement.spacedBy(4.dp)
                ) {

                    for (i in 1..4) {

                        Box(
                            modifier = Modifier
                                .width(9.dp)
                                .height((i * 6 + 4).dp)
                                .background(
                                    if (mobileLevel >= i)
                                        Cyan
                                    else
                                        Color(0xFF123747)
                                )
                        )
                    }

                    Spacer(Modifier.width(4.dp))

                    Text(
                        text = if (mobileLevel in 0..4)
                            "$mobileLevel/4" else "N/D",
                        color = Color(0xFFB5F5FF),
                        fontSize = 17.sp
                    )
                }

                Text(
                    networkType,
                    color = Cyan.copy(alpha = 0.75f),
                    fontSize = 9.sp
                )
            }
        }

        Surface(
            modifier = Modifier.weight(1f),
            color = Color(0xFF091D2A),
            shape = androidx.compose.foundation.shape
                .RoundedCornerShape(8.dp),
            border = androidx.compose.foundation.BorderStroke(
                1.dp,
                Cyan.copy(alpha = 0.35f)
            )
        ) {

            Column(
                modifier = Modifier.padding(10.dp)
            ) {

                Text(
                    "WIFI",
                    color = Cyan,
                    fontSize = 10.sp
                )

                Spacer(Modifier.height(5.dp))

                Text(
                    wifiStatus,
                    color = Color(0xFFB5F5FF),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )

                Text(
                    "STATUS MODUŁU",
                    color = Cyan.copy(alpha = 0.75f),
                    fontSize = 9.sp
                )
            }
        }
    }
}
