package com.example.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.billing.BillingRepository
import com.example.data.billing.CreditPack
import com.example.data.billing.PlanOption
import com.example.data.billing.PremiumConfig
import com.example.data.billing.PremiumStatus
import com.example.ui.theme.LightGreen
import com.example.ui.theme.PrimaryGreen
import java.text.DateFormat
import java.util.Date

private val premiumBenefits = listOf(
    "Identifikasi tanaman tanpa batas",
    "Dokter Tanaman: diagnosis penyakit & hama dari foto",
    "Chat AI tanya jawab perawatan kebun",
    "Bandingkan foto pertumbuhan dengan AI",
)

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Layar berlangganan Kenali Tanaman Premium.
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

    LaunchedEffect(Unit) { billing.loadPlans() }
    LaunchedEffect(Unit) { billing.messages.collect { notice = it } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Kembali")
            }
            Text("Kenali Tanaman Premium", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }

        if (reason != null && !premium.isPremium) {
            Surface(color = LightGreen, shape = RoundedCornerShape(14.dp)) {
                Text(reason, modifier = Modifier.padding(14.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }

        if (premium.isPremium) {
            ActivePremiumCard(premium = premium, onManage = { openManageSubscription(context) })
            Button(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("Lanjutkan") }
            return@Column
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            premiumBenefits.forEach { benefit ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = PrimaryGreen, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(benefit, style = MaterialTheme.typography.bodyLarge)
                }
            }
            Text(
                "Versi gratis: ${PremiumConfig.FREE_IDENTIFICATIONS_PER_DAY} identifikasi per hari, katalog, panduan, dan Kebun Saya.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (isDemoMode) {
            Text(
                "Masuk dengan akun Google agar langganan tersimpan di akun Anda dan bisa dipakai lagi saat ganti HP.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Button(onClick = onSignInWithGoogle, modifier = Modifier.fillMaxWidth()) { Text("Masuk dengan Google") }
            return@Column
        }

        when {
            plans.isNotEmpty() -> {
                plans.forEach { plan ->
                    PlanCard(plan = plan, selected = plan.basePlanId == selectedPlan, onSelect = { selectedPlan = plan.basePlanId })
                }
                val chosen = plans.firstOrNull { it.basePlanId == selectedPlan } ?: plans.first()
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
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) {
                    Text(if (chosen.trialDays != null) "Mulai ${chosen.trialDays} hari gratis" else "Berlangganan sekarang")
                }
                Text(
                    subscriptionTerms(chosen),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            plansError != null -> Text(plansError.orEmpty(), color = MaterialTheme.colorScheme.error)
            else -> Row(horizontalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth()) {
                CircularProgressIndicator()
            }
        }

        if (creditPacks.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text("Atau beli paket kredit", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                "1 kredit = 1 identifikasi foto atau 1 diagnosis Dokter Tanaman. Kredit tidak kedaluwarsa. " +
                    "Saldo Anda: ${premium.credits} kredit.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            creditPacks.forEach { pack ->
                CreditPackRow(
                    pack = pack,
                    enabled = !busy,
                    onBuy = {
                        val activity = context.findActivity()
                        if (activity == null) {
                            notice = "Tidak bisa membuka pembayaran dari layar ini."
                        } else {
                            billing.launchCreditPurchase(activity, pack, currentUserId)
                        }
                    },
                )
            }
        }

        var promoCode by rememberSaveable { mutableStateOf("") }
        Spacer(Modifier.height(6.dp))
        Text("Punya kode promo?", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = promoCode,
                onValueChange = { promoCode = it.uppercase().take(32) },
                placeholder = { Text("Contoh: SAHABATKEBUN") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = { billing.redeemPromoCode(promoCode) },
                enabled = !busy && promoCode.trim().length >= 3,
            ) { Text("Tukar") }
        }

        if (busy) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text("Memeriksa langganan…", style = MaterialTheme.typography.bodyMedium)
            }
        }
        notice?.let { Text(it, color = PrimaryGreen, style = MaterialTheme.typography.bodyMedium) }

        TextButton(onClick = { billing.restorePurchases(currentUserId) }, modifier = Modifier.fillMaxWidth()) {
            Text("Pulihkan pembelian")
        }
    }
}

@Composable
private fun PlanCard(plan: PlanOption, selected: Boolean, onSelect: () -> Unit) {
    val isYearly = plan.basePlanId == PremiumConfig.BASE_PLAN_YEARLY
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onSelect),
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) PrimaryGreen else MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = if (selected) LightGreen else MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (isYearly) "Tahunan" else "Bulanan",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                if (isYearly) {
                    Surface(color = PrimaryGreen, shape = RoundedCornerShape(50)) {
                        Text(
                            "Paling hemat",
                            color = MaterialTheme.colorScheme.onPrimary,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }
            Text("${plan.price} / ${plan.periodLabel}", style = MaterialTheme.typography.titleLarge)
            plan.trialDays?.let {
                Text("Gratis $it hari pertama", color = PrimaryGreen, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun CreditPackRow(pack: CreditPack, enabled: Boolean, onBuy: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("${pack.credits} kredit", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(pack.price, style = MaterialTheme.typography.bodyMedium)
            }
            OutlinedButton(onClick = onBuy, enabled = enabled) { Text("Beli") }
        }
    }
}

@Composable
private fun ActivePremiumCard(premium: PremiumStatus, onManage: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = LightGreen)) {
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
        color = LightGreen,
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
