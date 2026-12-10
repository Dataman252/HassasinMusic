package com.hassasin.music

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Live battery and charging facts, from what Android (and some phone makers) share with apps: the battery broadcast,
 * BatteryManager and, for the design capacity, Android's power profile. The charging protocol itself (USB PD, QC,
 * vivo FlashCharge…) is never shared with apps, so the speed verdict compares the power going in now with the
 * charger's rating where the phone reports one.
 */
object ChargeInfo {
    data class Now(
        val charging: Boolean,
        val full: Boolean,
        val source: String,          // "Wall charger", "USB port", "Wireless", "Dock", "Battery"
        val level: Int,              // %
        val currentMa: Int?,         // into the battery (+) or out of it (-)
        val voltageMv: Int?,
        val tempC: Double?,
        val health: String,
        val cycles: Int?,
        val chargerW: Double?,       // the charger's rating, where the phone reports it
        val chargerFrom: String,     // where that rating came from
        val vendorSpeed: Int?,       // vivo's own speed level
        val chargeNowMah: Int?,
        val fullNowMah: Int?,        // what a full charge holds today (from the charge counter)
        val designMah: Int?,         // what it held when new (Android's power profile)
        val minutesToFull: Long?,
        val technology: String? = null,
        val avgMa: Int? = null,          // average current, as the battery reports it (smoother than now)
        val chargeMode: String? = null,  // normal / adaptive / long life (stops near 80%) / paused for heat or cold
        val heat: String? = null,        // the phone's own heat level (how much it is holding itself back)
        val heatLevel: Int = 0,
        val saver: Boolean = false,
        val badCharger: Boolean = false,
        val reverseWireless: Boolean = false,
        val vendorEstimateMin: Int? = null,
        val socDecimal: Int? = null,
        val low: Boolean = false,
    ) {
        val watts: Double? get() = if (currentMa != null && voltageMv != null) abs(currentMa) * voltageMv / 1_000_000.0 else null
    }

    private var designCache: Int? = null
    private var designRead = false

    fun read(context: Context): Now? {
        val i: Intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1).let { l -> val s = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100); if (l >= 0 && s > 0) l * 100 / s else -1 }
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING
        val full = status == BatteryManager.BATTERY_STATUS_FULL
        // Most phones report µA, a few mA; Android's sign convention is + while charging, but some phones flip it.
        val raw = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW).takeIf { it != Int.MIN_VALUE && it != 0 }
        val ma = raw?.let { val m = if (abs(it) > 20_000) it / 1000 else it; val a = abs(m); if (charging) a else -a }
        val mv = i.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1).takeIf { it > 0 }?.let { if (it < 100) it * 1000 else it }
        val temp = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE).takeIf { it != Int.MIN_VALUE }?.div(10.0)
        val health = when (i.getIntExtra(BatteryManager.EXTRA_HEALTH, 0)) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheating"
            BatteryManager.BATTERY_HEALTH_DEAD -> "Worn out"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Over voltage"
            BatteryManager.BATTERY_HEALTH_COLD -> "Too cold"
            BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "Fault"
            else -> "Unknown"
        }
        val cycles = i.getIntExtra("android.os.extra.CYCLE_COUNT", -1).takeIf { it >= 0 }
        // The charger's rating: Android's own extras (µA × µV), else what some makers add (vivo: adapter_power in W).
        val maxUa = i.getIntExtra("max_charging_current", 0)
        val maxUv = i.getIntExtra("max_charging_voltage", 0).let { if (it == 0 && maxUa > 0) 5_000_000 else it }
        val vendorW = i.getIntExtra("adapter_power", 0)
        val (chargerW, from) = when {
            plugged == 0 -> null to ""
            vendorW > 0 -> vendorW.toDouble() to "reported by the phone"
            maxUa > 0 -> maxUa.toDouble() * maxUv / 1e12 to "reported by Android"
            else -> null to ""
        }
        val vendorSpeed = i.getIntExtra("charging_speed", -1).takeIf { it >= 0 && plugged != 0 }
        val counter = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER).takeIf { it > 0 && it != Int.MIN_VALUE }
            ?: i.getIntExtra("charge_counter", -1).takeIf { it > 0 }
        val nowMah = counter?.let { if (it > 100_000) it / 1000 else it }
        val fullMah = if (nowMah != null && level in 10..100) nowMah * 100 / level else null
        val toFull = if (charging && Build.VERSION.SDK_INT >= 28) bm.computeChargeTimeRemaining().takeIf { it > 0 }?.div(60_000) else null
        val avg = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE).takeIf { it != Int.MIN_VALUE && it != 0 }
            ?.let { val m = if (abs(it) > 20_000) it / 1000 else it; val a = abs(m); if (charging) a else -a }
        // Android 14+: the battery's charging state (Health HAL BatteryChargingState).
        val mode = when (i.getIntExtra("android.os.extra.CHARGING_STATUS", 0)) {
            1 -> "Normal"
            2 -> "Paused: the battery is too cold"
            3 -> "Held back: the battery is too hot"
            4 -> "Battery protection: stops around 80%"
            5 -> "Adaptive: the phone paces charging to your routine"
            else -> null
        }
        val pm = context.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
        val thermal = if (Build.VERSION.SDK_INT >= 29) pm.currentThermalStatus else 0
        val heat = when (thermal) {
            0 -> "Normal"
            1 -> "Light: a little warm, nothing held back yet"
            2 -> "Moderate: the phone slows itself (and charging) to cool down"
            3 -> "Severe: performance and charging cut back"
            4 -> "Critical: heavily throttled"
            5 -> "Emergency: features being turned off"
            6 -> "About to shut down from heat"
            else -> null
        }
        return Now(
            charging, full, when (plugged) {
                BatteryManager.BATTERY_PLUGGED_AC -> "Wall charger"
                BatteryManager.BATTERY_PLUGGED_USB -> "USB port"
                BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Wireless"
                8 -> "Dock"
                else -> "Battery"
            }, level, ma, mv, temp, health, cycles, chargerW, from, vendorSpeed, nowMah, fullMah, design(context), toFull,
            technology = i.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY)?.takeIf { it.isNotBlank() },
            avgMa = avg,
            chargeMode = mode,
            heat = heat,
            heatLevel = thermal,
            saver = pm.isPowerSaveMode,
            badCharger = i.getIntExtra("invalid_charger", 0) != 0,
            reverseWireless = i.getIntExtra("reverse_wireless_chg_state", 0) != 0,
            vendorEstimateMin = i.getIntExtra("estimated_time", 0).takeIf { it > 0 },
            socDecimal = i.getIntExtra("soc_decimal", 0).takeIf { it in 1..99 },
            low = i.getBooleanExtra(BatteryManager.EXTRA_BATTERY_LOW, false),
        )
    }

    /** The battery's design capacity, from Android's power profile (most phones fill it in). */
    private fun design(context: Context): Int? {
        if (designRead) return designCache
        designRead = true
        designCache = runCatching {
            val c = Class.forName("com.android.internal.os.PowerProfile")
            val p = c.getConstructor(Context::class.java).newInstance(context)
            (c.getMethod("getBatteryCapacity").invoke(p) as Double).roundToInt()
        }.getOrNull()?.takeIf { it in 500..30_000 }
        return designCache
    }

    /** Is the phone taking in as much as the charger and its own limits allow right now — and if not, why. */
    fun verdict(n: Now): Pair<String, Int> {   // level: 0 good, 1 note, 2 slow
        if (n.full) return "Full: the phone has stopped charging" to 0
        if (!n.charging) return "Not charging" to 1
        val w = n.watts
        val rated = n.chargerW
        val reasons = buildList {
            if (n.level >= 80) add("the battery is ${n.level}%: every phone slows right down above about 80% to protect it")
            else if (n.level >= 40) add("the battery is ${n.level}%: fast charging is fastest when the battery is low and eases off as it fills")
            if ((n.tempC ?: 0.0) >= 40) add("the battery is warm (${"%.0f".format(n.tempC)} °C): the phone slows charging to cool it")
            if (n.source == "USB port") add("it is plugged into a computer's USB port, which gives little power")
        }
        return when {
            w == null -> "Charging (this phone does not share the current)" to 1
            rated != null && w >= rated * 0.6 -> "Yes, full speed: about ${"%.0f".format(w)} W of the charger's ${"%.0f".format(rated)} W" to 0
            rated != null -> "Not at full speed: about ${"%.0f".format(w)} W of the charger's ${"%.0f".format(rated)} W" +
                (if (reasons.isNotEmpty()) ", because ${reasons.joinToString("; ")}" else ". Using the phone while it charges, a weaker cable or a warm phone slow it down") to 1
            w >= 15 -> "Fast charging: about ${"%.0f".format(w)} W" + (rated?.let { " (charger ${"%.0f".format(it)} W)" } ?: "") to 0
            reasons.isNotEmpty() -> "Slower now (${"%.0f".format(w)} W): ${reasons.joinToString("; ")}" to 1
            w >= 7.5 -> "Normal speed: about ${"%.0f".format(w)} W" + (rated?.let { " of the charger's ${"%.0f".format(it)} W" } ?: "") to 1
            else -> "Slow: about ${"%.1f".format(w)} W. A fast charger and cable, and using the phone less, help" to 2
        }
    }
}

/** The CPU · battery figures of the output chain, opened up: live charging and battery facts, every second. */
@Composable
fun ChargingDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    var n by remember { mutableStateOf(ChargeInfo.read(context)) }
    var cpu by remember { mutableStateOf<Double?>(null) }
    var peakW by remember { mutableStateOf(0.0) }
    LaunchedEffect(Unit) {
        OutputChain.cpuPercent()
        while (true) {
            delay(1000)
            n = ChargeInfo.read(context)
            cpu = OutputChain.cpuPercent()
            n?.takeIf { it.charging }?.watts?.let { if (it > peakW) peakW = it }
        }
    }
    Dialog(onDismissRequest = onClose) {
        val shape = RoundedCornerShape(26.dp)
        Column(
            Modifier.widthIn(max = 440.dp).clip(shape)
                .background(Brush.verticalGradient(listOf(Color(0xFF1E1A33), Color(0xFF0E0D16))))
                .border(1.dp, Color.White.copy(alpha = 0.14f), shape)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val now = n
            Text(if (now?.charging == true) "⚡ CHARGING" else "BATTERY", style = eyebrow())
            if (now == null) { Text("Android did not share the battery state.", style = body(13.sp, color = C.TextMid)); return@Column }
            Text(
                now.watts?.let { (if (now.charging) "%.1f W in" else "%.1f W out").format(it) } ?: "${now.level}%",
                style = display(30.sp),
            )
            Text(
                listOfNotNull(now.currentMa?.let { "${abs(it)} mA" }, now.voltageMv?.let { "%.2f V".format(it / 1000.0) }, "${now.level}%").joinToString(" · ") + " · live",
                style = mono(12.sp, color = C.TextMid),
            )
            val (text, lvl) = ChargeInfo.verdict(now)
            Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(top = 6.dp)) {
                Box(Modifier.padding(top = 5.dp).size(9.dp).clip(CircleShape).background(when (lvl) { 0 -> C.Ok; 1 -> C.Amber; else -> Color(0xFFFF6B6B) }))
                Spacer(Modifier.width(8.dp))
                Text(text, style = body(13.sp, FontWeight.Bold))
            }
            Spacer(Modifier.height(8.dp))
            Text("CHARGING", style = eyebrow())
            if (now.badCharger) Fact("⚠ Charger", "The phone says this charger or cable is not compatible: it may charge slowly or not at all")
            if (now.reverseWireless) Fact("Reverse wireless", "On: the phone is charging another device")
            Fact("Power source", now.source)
            now.chargeMode?.let { Fact("Charging mode", it) }
            if (now.charging || now.chargerW != null) {
                Fact("Top speed possible", now.chargerW?.let { "%.0f W (charger rating, ${now.chargerFrom})".format(it) } ?: "Not shared by this phone")
                Fact("Phone's own limit", "Not shared with apps by Android" + if (now.chargerW != null) "; the charger rating is the most it can reach" else "")
                Fact("Protocol", "Not shared with apps by Android (PD, QC and makers' fast charging are agreed inside the phone)")
                now.vendorSpeed?.let { Fact("Phone's speed level", "$it (the maker's own scale)") }
                now.vendorEstimateMin?.let { Fact("Phone's estimate", if (it >= 60) "${it / 60} h ${it % 60} min" else "$it min") }
                if (peakW > 0) Fact("Fastest seen now", "%.1f W".format(peakW))
                now.minutesToFull?.let { Fact("Full in", if (it >= 60) "${it / 60} h ${it % 60} min" else "$it min") }
            }
            Spacer(Modifier.height(8.dp))
            Text("BATTERY", style = eyebrow())
            Fact("Level", "${now.level}" + (now.socDecimal?.let { ".%02d".format(it).trimEnd('0') } ?: "") + "%" + if (now.low) " (low)" else "")
            now.technology?.let { Fact("Type", it) }
            now.designMah?.let { Fact("Capacity (new)", "$it mAh") }
            now.fullNowMah?.let { f ->
                Fact("Holds when full now", "about $f mAh" + (now.designMah?.let { d -> " (${(f * 100 / d).coerceAtMost(100)}% of new)" } ?: ""))
            }
            now.chargeNowMah?.let { Fact("In it now", "$it mAh") }
            now.cycles?.let { Fact("Charge cycles", "$it") }
            now.tempC?.let { Fact("Temperature", "%.1f °C".format(it)) }
            Fact("Health", now.health)
            now.avgMa?.let { Fact("Average current", "${abs(it)} mA ${if (it >= 0) "in" else "out"}") }
            now.heat?.let { Fact("Phone heat level", it) }
            Fact("Battery saver", if (now.saver) "On (the phone limits background work and speed)" else "Off")
            Spacer(Modifier.height(8.dp))
            Text("THIS APP", style = eyebrow())
            Fact("CPU", cpu?.let { "%.1f%% of one core".format(it) } ?: "…")
            if (!now.charging) now.currentMa?.let { Fact("Whole phone draws", "${abs(it)} mA") }
            Text("Updated every second. The charger's rating and protocol are only shown where the phone shares them.", style = body(11.sp, color = C.TextLow), modifier = Modifier.padding(top = 8.dp))
            Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) { Chip("Close", false) { onClose() } }
        }
    }
}

@Composable
private fun Fact(title: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(title, style = body(12.sp, color = C.TextMid), modifier = Modifier.width(140.dp))
        Text(value, style = body(12.sp, FontWeight.Medium), modifier = Modifier.weight(1f))
    }
}
