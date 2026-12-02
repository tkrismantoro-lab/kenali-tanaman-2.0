package com.example.ui.screens

import com.example.ui.components.SectionCard
import com.example.data.reminders.TaskDates
import com.example.data.reminders.ReminderStore
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.LockOpen
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.EventAvailable
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MedicalServices
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.billing.BillingRepository
import com.example.data.billing.CreditPack
import com.example.data.billing.PlanOption
import com.example.data.billing.PremiumConfig
import com.example.data.billing.PremiumStatus
import com.example.ui.components.BottomActionBar
import com.example.ui.components.IconBadge
import com.example.ui.theme.DarkGreen
import com.example.ui.theme.LightGreen
import com.example.ui.theme.PrimaryGreen
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Currency
import java.util.Date
import java.util.Locale

/** Satu fitur Premium yang dipamerkan di layar berlangganan. */
private data class PremiumFeature(val icon: ImageVector, val tint: Color, val title: String, val desc: String)

private val premiumFeatures = listOf(
    PremiumFeature(Icons.Rounded.CameraAlt, Color(0xFF2E7D32), "Identifikasi tanpa batas", "Foto tanaman sebanyak apa pun, kapan pun"),
    PremiumFeature(Icons.Rounded.MedicalServices, Color(0xFFDC2626), "Dokter Tanaman", "Diagnosis penyakit & hama dari foto"),
    PremiumFeature(Icons.AutoMirrored.Rounded.Chat, Color(0xFF2563EB), "Chat AI Kebun", "Tanya apa saja soal perawatan"),
    PremiumFeature(Icons.Rounded.Insights, Color(0xFFD97706), "Pantau pertumbuhan", "Bandingkan foto sebelum & sesudah"),
)

/** Baris tabel Gratis vs Premium: null = tidak tersedia, "" = tersedia (centang), teks = keterangan. */
private val comparisonRows = listOf(
    Triple("Identifikasi foto", "${PremiumConfig.FREE_IDENTIFICATIONS_PER_DAY}x/hari", "Tanpa batas"),
    Triple("Dokter Tanaman", "Pakai kredit", ""),
    Triple("Chat AI Kebun", null, ""),
    Triple("Bandingkan foto", null, ""),
    Triple("Katalog & panduan", "", ""),
    Triple("Kebun Saya & pengingat", "", ""),
)

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun formatMoney(micros: Long, currencyCode: String): String {
    val format = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("id-ID"))
    runCatching { format.currency = Currency.getInstance(currencyCode) }
    format.maximumFractionDigits = 0
    return format.format(micros / 1_000_000.0).replace(" ", "")
}

/** Persen hemat paket tahunan dibanding 12x bulanan, atau null bila tidak bisa dihitung. */
private fun yearlySavingPercent(plans: List<PlanOption>): Int? {
    val monthly = plans.firstOrNull { it.basePlanId == PremiumConfig.BASE_PLAN_MONTHLY }?.priceMicros ?: return null
    val yearly = plans.firstOrNull { it.basePlanId == PremiumConfig.BASE_PLAN_YEARLY }?.priceMicros ?: return null
    if (monthly <= 0 || yearly <= 0) return null
    val pct = ((1 - yearly.toDouble() / (monthly * 12.0)) * 100).toInt()
    return pct.takeIf { it in 5..90 }
}

/**
 * Layar berlangganan Teman Kebun Premium. Pola tata letak mengikuti aplikasi tanaman global:
 * gambar besar di atas, fitur berikon, tabel Gratis vs Premium, kartu paket dengan label "Paling hemat",
 * baris kepercayaan, dan tombol utama yang menempel di bawah.
 * [reason] menjelaskan kenapa layar ini muncul (mis. jatah gratis habis), boleh null.
 */
@Composable
fun PremiumPaywallScreen(
    premium: PremiumStatus,
    currentUserId: String,
    isDemoMode: Boolean,
    reason: String?,
    onSignInWithGoogle: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val billing = remember { BillingRepository.get(context) }
    val plans by billing.plans.collectAsStateWithLifecycle()
    val creditPacks by billing.creditPacks.collectAsStateWithLifecycle()
    val plansError by billing.plansError.collectAsStateWithLifecycle()
    val busy by billing.busy.collectAsStateWithLifecycle()
    var notice by remember { mutableStateOf<String?>(null) }
    var selectedPlan by rememberSaveable { mutableStateOf(PremiumConfig.BASE_PLAN_YEARLY) }
    var showPromo by rememberSaveable { mutableStateOf(false) }
    var promoCode by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(Unit) { billing.loadPlans() }
    LaunchedEffect(Unit) { billing.messages.collect { notice = it } }

    val chosen = plans.firstOrNull { it.basePlanId == selectedPlan } ?: plans.firstOrNull()
    val saving = yearlySavingPercent(plans)

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            PremiumHero(isPremium = premium.isPremium, onBack = onBack)

            Column(
                modifier = Modifier.padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (reason != null && !premium.isPremium) ReasonBanner(reason)

                if (premium.isPremium) {
                    ActivePremiumCard(premium = premium, onManage = { openManageSubscription(context) })
                }

                FeatureGrid()

                if (!premium.isPremium) {
                    ComparisonTable()

                    if (!isDemoMode) {
                        SectionTitle("Pilih paket")
                        when {
                            plans.isNotEmpty() -> plans.forEach { plan ->
                                PlanCard(
                                    plan = plan,
                                    selected = plan.basePlanId == chosen?.basePlanId,
                                    savingPercent = if (plan.basePlanId == PremiumConfig.BASE_PLAN_YEARLY) saving else null,
                                    onSelect = { selectedPlan = plan.basePlanId },
                                )
                            }
                            plansError != null -> InfoCard(
                                "Harga paket akan tampil di sini setelah aplikasi dipasang dari Google Play " +
                                    "dan produk langganan aktif di Play Console.",
                            )
                            else -> Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator()
                            }
                        }
                        chosen?.trialDays?.let { TrialTimeline(plan = chosen, trialDays = it) }
                        TrustRow()

                        if (creditPacks.isNotEmpty()) {
                            SectionTitle("Hanya sesekali? Beli kredit")
                            Text(
                                "1 kredit = 1 identifikasi atau 1 diagnosis Dokter Tanaman. Tidak kedaluwarsa. " +
                                    "Saldo Anda: ${premium.credits} kredit.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                creditPacks.forEach { pack ->
                                    CreditPackCard(pack = pack, enabled = !busy) {
                                        val activity = context.findActivity()
                                        if (activity == null) {
                                            notice = "Tidak bisa membuka pembayaran dari layar ini."
                                        } else {
                                            billing.launchCreditPurchase(activity, pack, currentUserId)
                                        }
                                    }
                                }
                            }
                        }

                        // Kode promo & pulihkan pembelian: tersedia, tapi tidak mengganggu.
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            TextButton(onClick = { showPromo = !showPromo }) { Text("Punya kode promo?") }
                            TextButton(onClick = { billing.restorePurchases(currentUserId) }) { Text("Pulihkan pembelian") }
                        }
                        AnimatedVisibility(visible = showPromo) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = promoCode,
                                    onValueChange = { promoCode = it.uppercase().take(32) },
                                    placeholder = { Text("Contoh: SAHABATKEBUN") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(8.dp))
                                Button(
                                    onClick = { billing.redeemPromoCode(promoCode) },
                                    enabled = !busy && promoCode.trim().length >= 3,
                                ) { Text("Tukar") }
                            }
                        }
                    }
                }

                if (busy) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("Memproses…", style = MaterialTheme.typography.bodyMedium)
                    }
                }
                notice?.let {
                    Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(14.dp)) {
                        Text(it, color = MaterialTheme.colorScheme.onPrimaryContainer, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(12.dp))
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }

        // Tombol utama yang selalu terlihat.
        when {
            premium.isPremium -> BottomActionBar {
                Button(onClick = onBack, modifier = Modifier.fillMaxWidth().height(54.dp)) { Text("Lanjutkan") }
            }
            isDemoMode -> BottomActionBar {
                Button(onClick = onSignInWithGoogle, modifier = Modifier.fillMaxWidth().height(54.dp)) {
                    Text("Masuk dengan Google untuk berlangganan", style = MaterialTheme.typography.titleMedium)
                }
                Text(
                    "Langganan tersimpan di akun Anda dan tetap aktif saat ganti HP.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            chosen != null -> BottomActionBar {
                Button(
                    onClick = {
                        val activity = context.findActivity()
                        if (activity == null) {
                            notice = "Tidak bisa membuka pembayaran dari layar ini."
                        } else {
                            billing.launchPurchase(activity, chosen, currentUserId)
                        }
                    },
                    enabled = !busy,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                ) {
                    Text(
                        if (chosen.trialDays != null) "Mulai ${chosen.trialDays} Hari Gratis" else "Berlangganan Sekarang",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Text(
                    subscriptionTerms(chosen),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun PremiumHero(isPremium: Boolean, onBack: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(250.dp)) {
        Image(
            painter = painterResource(R.drawable.img_hero_garden),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to Color(0x33000000),
                    0.45f to Color(0x66102A1D),
                    1f to Color(0xF0102A1D),
                ),
            ),
        )
        Surface(
            shape = CircleShape,
            color = Color.White.copy(alpha = 0.9f),
            modifier = Modifier.padding(12.dp).size(42.dp),
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Kembali", tint = DarkGreen)
            }
        }
        Column(Modifier.align(Alignment.BottomStart).padding(20.dp)) {
            Surface(shape = RoundedCornerShape(50), color = Color(0xFFFFC94D)) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.WorkspacePremium, contentDescription = null, tint = DarkGreen, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("TEMAN KEBUN PREMIUM", color = DarkGreen, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                if (isPremium) "Terima kasih sudah berlangganan!" else "Kebun sehat, tanpa batas",
                color = Color.White,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "Semua fitur AI untuk mengenali, merawat, dan menyelamatkan tanamanmu.",
                color = Color.White.copy(alpha = 0.88f),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun ReasonBanner(reason: String) {
    Surface(color = Color(0xFFFEF3C7), shape = RoundedCornerShape(16.dp), modifier = Modifier.padding(top = 16.dp)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Lock, contentDescription = null, tint = Color(0xFFB45309), modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Text(reason, color = Color(0xFF78350F), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
}

@Composable
private fun FeatureGrid() {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 16.dp)) {
        SectionTitle("Yang kamu dapatkan")
        premiumFeatures.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { f ->
                    Card(
                        modifier = Modifier.weight(1f).height(150.dp),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            IconBadge(icon = f.icon, tint = f.tint)
                            Text(f.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 2)
                            Text(
                                f.desc,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 3,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ComparisonTable() {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(vertical = 6.dp)) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Fitur", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1.4f))
                Text("Gratis", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                Surface(color = PrimaryGreen, shape = RoundedCornerShape(50), modifier = Modifier.weight(1f)) {
                    Text("Premium", color = Color.White, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center, modifier = Modifier.padding(vertical = 4.dp))
                }
            }
            comparisonRows.forEach { (feature, free, pro) ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(feature, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1.4f))
                    ComparisonCell(free, highlight = false, modifier = Modifier.weight(1f))
                    ComparisonCell(pro, highlight = true, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun ComparisonCell(value: String?, highlight: Boolean, modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        when {
            value == null -> Icon(Icons.Rounded.Close, contentDescription = "Tidak", tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size(20.dp))
            value.isEmpty() -> Icon(Icons.Rounded.Check, contentDescription = "Ya", tint = if (highlight) PrimaryGreen else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
            else -> Text(
                value,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (highlight) FontWeight.Bold else FontWeight.Normal,
                color = if (highlight) PrimaryGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun PlanCard(plan: PlanOption, selected: Boolean, savingPercent: Int?, onSelect: () -> Unit) {
    val isYearly = plan.basePlanId == PremiumConfig.BASE_PLAN_YEARLY
    Box {
        Card(
            modifier = Modifier.fillMaxWidth().padding(top = if (isYearly) 10.dp else 0.dp).clickable(onClick = onSelect),
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) PrimaryGreen else MaterialTheme.colorScheme.outlineVariant),
            colors = CardDefaults.cardColors(containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface),
        ) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                    contentDescription = null,
                    tint = if (selected) PrimaryGreen else MaterialTheme.colorScheme.outline,
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (isYearly) "Tahunan" else "Bulanan", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    val sub = if (isYearly && plan.priceMicros > 0) {
                        "≈ ${formatMoney(plan.priceMicros / 12, plan.currencyCode)}/bulan, ditagih per tahun"
                    } else {
                        "Ditagih setiap bulan"
                    }
                    Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    plan.trialDays?.let {
                        Text("Gratis $it hari pertama", style = MaterialTheme.typography.labelMedium, color = PrimaryGreen, fontWeight = FontWeight.Bold)
                    }
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(plan.price, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("/${plan.periodLabel}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (isYearly) {
            Surface(
                color = Color(0xFFFFC94D),
                shape = RoundedCornerShape(50),
                modifier = Modifier.align(Alignment.TopEnd).padding(end = 16.dp),
            ) {
                Text(
                    "Paling hemat" + (savingPercent?.let { " · Hemat $it%" } ?: ""),
                    color = DarkGreen,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
    }
}

/**
 * Garis waktu masa coba: menjelaskan kapan pengguna ditagih, supaya tidak takut "kepotong diam-diam".
 * Pola ini (Hari ini → pengingat → mulai bayar) dipakai aplikasi langganan global untuk menaikkan kepercayaan.
 */
@Composable
private fun TrialTimeline(plan: PlanOption, trialDays: Int) {
    val today = remember { TaskDates.today() }
    val reminderDay = (trialDays - ReminderStore.TRIAL_REMINDER_DAYS_BEFORE).coerceAtLeast(1)
    val steps = listOf(
        Triple(Icons.Rounded.LockOpen, "Hari ini · Rp0",
            "Semua fitur Premium langsung terbuka. Tidak ada tagihan selama masa coba."),
        Triple(Icons.Rounded.NotificationsActive, "Hari ke-$reminderDay · ${TaskDates.shortDate(today + reminderDay)}",
            "Kami kirim notifikasi pengingat bahwa masa coba hampir habis."),
        Triple(Icons.Rounded.Star, "Hari ke-$trialDays · ${TaskDates.shortDate(today + trialDays)}",
            "Langganan dimulai ${plan.price}/${plan.periodLabel}. Batalkan sebelum tanggal ini di Google Play, tanpa biaya."),
    )
    SectionCard(title = "Cara kerja coba gratis") {
        steps.forEachIndexed { index, (icon, title, text) ->
            Row(Modifier.fillMaxWidth()) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier.size(36.dp).background(
                            if (index == 0) PrimaryGreen else MaterialTheme.colorScheme.primaryContainer,
                            CircleShape,
                        ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            icon, contentDescription = null, modifier = Modifier.size(20.dp),
                            tint = if (index == 0) Color.White else MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                    if (index < steps.lastIndex) {
                        Box(Modifier.width(2.dp).height(34.dp).background(MaterialTheme.colorScheme.outlineVariant))
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f).padding(top = 6.dp)) {
                    Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun TrustRow() {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        TrustItem(Icons.Rounded.Lock, "Aman lewat\nGoogle Play")
        TrustItem(Icons.Rounded.EventAvailable, "Batalkan\nkapan saja")
        TrustItem(Icons.Rounded.Verified, "Tanpa paket\nmingguan")
    }
}

@Composable
private fun TrustItem(icon: ImageVector, text: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(104.dp)) {
        Icon(icon, contentDescription = null, tint = PrimaryGreen, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(4.dp))
        Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

@Composable
private fun InfoCard(text: String) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(16.dp)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Info, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun CreditPackCard(pack: CreditPack, enabled: Boolean, onBuy: () -> Unit) {
    Card(
        modifier = Modifier.width(130.dp),
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("${pack.credits}", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = PrimaryGreen)
            Text("kredit", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Text(pack.price, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onBuy, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text("Beli") }
        }
    }
}

@Composable
private fun ActivePremiumCard(premium: PremiumStatus, onManage: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Column(Modifier.fillMaxWidth().padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Rounded.WorkspacePremium, contentDescription = null, tint = PrimaryGreen, modifier = Modifier.size(40.dp))
            Spacer(Modifier.height(6.dp))
            Text("Premium aktif", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(premiumDetail(premium), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(10.dp))
            OutlinedButton(onClick = onManage) { Text("Kelola langganan di Google Play") }
        }
    }
}

private fun premiumDetail(premium: PremiumStatus): String {
    val plan = when (premium.basePlanId) {
        PremiumConfig.BASE_PLAN_YEARLY -> "Paket tahunan"
        PremiumConfig.BASE_PLAN_MONTHLY -> "Paket bulanan"
        else -> "Langganan"
    }
    val date = premium.expiryMillis?.let { DateFormat.getDateInstance(DateFormat.LONG).format(Date(it)) }
    return when {
        date == null -> plan
        premium.autoRenewing -> "$plan · diperpanjang otomatis pada $date"
        else -> "$plan · berakhir pada $date"
    }
}

private fun subscriptionTerms(plan: PlanOption): String {
    val trial = plan.trialDays?.let { "Gratis $it hari, lalu " } ?: ""
    return "${trial}${plan.price} per ${plan.periodLabel}. Diperpanjang otomatis sampai dibatalkan. " +
        "Batalkan kapan saja di Google Play → Pembayaran & langganan" +
        (plan.trialDays?.let { " sebelum masa coba berakhir agar tidak ditagih" } ?: "") + "."
}

private fun openManageSubscription(context: Context) {
    val uri = Uri.parse(PremiumConfig.manageSubscriptionUrl(context.packageName))
    context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** Kartu kecil status premium / sisa jatah gratis, untuk layar Identifikasi dan Profil. */
@Composable
fun PremiumStatusBanner(
    premium: PremiumStatus,
    freeRemaining: Int?,
    onOpenPremium: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (premium.loading) return
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = RoundedCornerShape(14.dp),
        modifier = modifier.fillMaxWidth().clickable(onClick = onOpenPremium),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.WorkspacePremium, contentDescription = null, tint = PrimaryGreen, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Text(
                when {
                    premium.isPremium -> "Premium aktif"
                    freeRemaining != null ->
                        "Gratis hari ini: $freeRemaining dari ${PremiumConfig.FREE_IDENTIFICATIONS_PER_DAY}" +
                            if (premium.credits > 0) " · Kredit: ${premium.credits}" else ""
                    premium.credits > 0 -> "Saldo kredit: ${premium.credits}"
                    else -> "Coba Premium: semua fitur AI tanpa batas"
                },
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            if (!premium.isPremium) {
                Text("Upgrade", color = PrimaryGreen, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}
