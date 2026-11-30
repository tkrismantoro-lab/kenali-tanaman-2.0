"use strict";

const crypto = require("node:crypto");

/** Nilai yang dikirim aplikasi sebagai obfuscatedAccountId: SHA-256 dari UID Firebase (hex). */
function accountIdFor(uid) {
  return crypto.createHash("sha256").update(uid).digest("hex");
}

/** Kunci dokumen untuk token pembelian (token asli terlalu panjang dan tidak perlu disimpan). */
function tokenKey(purchaseToken) {
  return crypto.createHash("sha256").update(purchaseToken).digest("hex");
}

// Status langganan yang masih memberi akses premium (selama expiryTime belum lewat).
// CANCELED: pengguna mematikan perpanjangan otomatis, tetapi masa bayarnya belum habis.
const ENTITLED_STATES = new Set([
  "SUBSCRIPTION_STATE_ACTIVE",
  "SUBSCRIPTION_STATE_IN_GRACE_PERIOD",
  "SUBSCRIPTION_STATE_CANCELED",
]);

/**
 * Menerjemahkan jawaban purchases.subscriptionsv2.get menjadi hak akses premium.
 * @param {object} sub SubscriptionPurchaseV2
 * @param {string} productId produk yang diharapkan (mis. "premium")
 * @param {number} nowMs waktu sekarang (ms)
 */
function evaluateSubscription(sub, productId, nowMs) {
  const items = (sub.lineItems || []).filter((li) => li.productId === productId);
  const expiryMs = items
    .map((li) => Date.parse(li.expiryTime || ""))
    .filter((t) => !Number.isNaN(t))
    .reduce((a, b) => Math.max(a, b), 0);
  const item = items[0] || {};
  const state = sub.subscriptionState || "SUBSCRIPTION_STATE_UNSPECIFIED";
  const active = items.length > 0 && ENTITLED_STATES.has(state) && expiryMs > nowMs;
  return {
    active,
    state,
    productId,
    basePlanId: (item.offerDetails && item.offerDetails.basePlanId) || null,
    offerId: (item.offerDetails && item.offerDetails.offerId) || null,
    expiryTimeMillis: expiryMs || null,
    autoRenewing: Boolean(item.autoRenewingPlan && item.autoRenewingPlan.autoRenewEnabled),
    testPurchase: Boolean(sub.testPurchase),
    needsAcknowledge: sub.acknowledgementState === "ACKNOWLEDGEMENT_STATE_PENDING",
    obfuscatedAccountId:
      (sub.externalAccountIdentifiers && sub.externalAccountIdentifiers.obfuscatedExternalAccountId) || null,
  };
}

/** Paket kredit (produk sekali beli, "consumable") -> jumlah kredit. Sama dengan PremiumConfig.CREDIT_PACKS di aplikasi. */
const CREDIT_PACKS = {
  kredit_15: 15,
  kredit_40: 40,
  kredit_100: 100,
};

/**
 * Menerjemahkan jawaban purchases.products.get (ProductPurchase) menjadi jumlah kredit.
 * purchaseState: 0 = dibayar, 1 = dibatalkan, 2 = tertunda.
 */
function evaluateCreditPurchase(purchase, productId) {
  const perPack = CREDIT_PACKS[productId] || 0;
  const quantity = Math.max(1, Number(purchase.quantity) || 1);
  const paid = purchase.purchaseState === 0;
  return {
    paid,
    pending: purchase.purchaseState === 2,
    credits: paid ? perPack * quantity : 0,
    consumed: purchase.consumptionState === 1,
    obfuscatedAccountId: purchase.obfuscatedExternalAccountId || null,
    testPurchase: purchase.purchaseType === 0,
  };
}

/** Huruf besar, tanpa spasi; hanya A-Z, 0-9, - dan _ (3–32 karakter). Null bila tidak sah. */
function normalizePromoCode(raw) {
  const code = String(raw || "").trim().toUpperCase().replace(/\s+/g, "");
  return /^[A-Z0-9_-]{3,32}$/.test(code) ? code : null;
}

/**
 * Memeriksa apakah kode promo masih bisa dipakai. `promo` adalah isi dokumen promoCodes/{KODE}:
 * { active: bool, credits: number, maxUses: number (0 = tanpa batas), uses: number, expiresAt: millis|null }
 * Mengembalikan null bila sah, atau pesan alasan penolakan.
 */
function promoRejection(promo, nowMs) {
  if (!promo || promo.active !== true) return "Kode promo tidak ditemukan atau sudah tidak aktif.";
  if (!(Number(promo.credits) > 0)) return "Kode promo tidak berisi kredit.";
  if (promo.expiresAt && Number(promo.expiresAt) <= nowMs) return "Kode promo sudah kedaluwarsa.";
  const maxUses = Number(promo.maxUses) || 0;
  if (maxUses > 0 && (Number(promo.uses) || 0) >= maxUses) return "Kuota kode promo sudah habis.";
  return null;
}

module.exports = {
  accountIdFor, tokenKey, evaluateSubscription, evaluateCreditPurchase, normalizePromoCode, promoRejection,
  CREDIT_PACKS, ENTITLED_STATES,
};
