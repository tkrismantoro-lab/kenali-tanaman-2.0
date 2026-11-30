"use strict";

/**
 * Cloud Functions Kenali Tanaman.
 *
 * verifyPlaySubscription: aplikasi mengirim token pembelian Google Play; fungsi ini menanyakan
 * statusnya langsung ke Google Play Developer API, lalu menulis hak akses premium ke
 * Firestore `entitlements/{uid}`. Aplikasi hanya boleh MEMBACA dokumen itu (lihat firestore.rules),
 * jadi status premium tidak bisa dipalsukan dari HP.
 *
 * verifyCreditPurchase: sama, untuk paket kredit (produk sekali beli). Kredit ditambahkan ke
 * `credits/{uid}.balance` tepat satu kali per token pembelian.
 *
 * useCredit: memotong 1 kredit setelah analisis AI berhasil (untuk pengguna non-premium).
 *
 * redeemPromoCode: menukar kode promo (dokumen promoCodes/{KODE} yang dibuat pemilik aplikasi di
 * Firebase Console) menjadi kredit, satu kali per akun per kode.
 */

const { onCall, HttpsError } = require("firebase-functions/v2/https");
const { setGlobalOptions } = require("firebase-functions/v2");
const logger = require("firebase-functions/logger");
const admin = require("firebase-admin");
const { google } = require("googleapis");
const {
  accountIdFor, tokenKey, evaluateSubscription, evaluateCreditPurchase, normalizePromoCode, promoRejection, CREDIT_PACKS,
} = require("./entitlement");

admin.initializeApp();
setGlobalOptions({ region: "asia-southeast2", maxInstances: 10 });

const PACKAGE_NAME = "id.kenalitanaman.app";
const PRODUCT_ID = "premium";

async function publisher() {
  const auth = new google.auth.GoogleAuth({
    scopes: ["https://www.googleapis.com/auth/androidpublisher"],
  });
  return google.androidpublisher({ version: "v3", auth: await auth.getClient() });
}

exports.verifyPlaySubscription = onCall({ enforceAppCheck: true }, async (request) => {
  const uid = request.auth && request.auth.uid;
  if (!uid) {
    throw new HttpsError("unauthenticated", "Masuk dengan akun Google terlebih dahulu.");
  }
  const purchaseToken = String((request.data && request.data.purchaseToken) || "");
  const productId = String((request.data && request.data.productId) || PRODUCT_ID);
  if (!purchaseToken || productId !== PRODUCT_ID) {
    throw new HttpsError("invalid-argument", "Data pembelian tidak lengkap.");
  }

  const db = admin.firestore();
  const tokenRef = db.collection("purchaseTokens").doc(tokenKey(purchaseToken));

  // Satu token pembelian hanya boleh dipakai satu akun.
  const tokenDoc = await tokenRef.get();
  if (tokenDoc.exists && tokenDoc.get("uid") !== uid) {
    throw new HttpsError("permission-denied", "Pembelian ini sudah terhubung ke akun lain.");
  }

  let sub;
  try {
    const api = await publisher();
    const res = await api.purchases.subscriptionsv2.get({ packageName: PACKAGE_NAME, token: purchaseToken });
    sub = res.data;
  } catch (err) {
    logger.error("subscriptionsv2.get failed", { code: err.code, message: err.message });
    if (err.code === 400 || err.code === 404 || err.code === 410) {
      throw new HttpsError("not-found", "Pembelian tidak ditemukan di Google Play.");
    }
    throw new HttpsError("unavailable", "Google Play belum bisa diperiksa. Coba lagi nanti.");
  }

  const result = evaluateSubscription(sub, PRODUCT_ID, Date.now());
  if (result.obfuscatedAccountId && result.obfuscatedAccountId !== accountIdFor(uid)) {
    throw new HttpsError("permission-denied", "Pembelian ini dibuat dari akun lain.");
  }

  if (result.active && result.needsAcknowledge) {
    try {
      const api = await publisher();
      await api.purchases.subscriptions.acknowledge({
        packageName: PACKAGE_NAME,
        subscriptionId: PRODUCT_ID,
        token: purchaseToken,
        requestBody: {},
      });
    } catch (err) {
      // Aplikasi juga mengakui pembelian dari sisi HP; kegagalan di sini tidak fatal.
      logger.warn("acknowledge failed", { code: err.code, message: err.message });
    }
  }

  const now = admin.firestore.FieldValue.serverTimestamp();
  await tokenRef.set({ uid, productId, updatedAt: now }, { merge: true });
  await db.collection("entitlements").doc(uid).set(
    {
      active: result.active,
      state: result.state,
      productId,
      basePlanId: result.basePlanId,
      offerId: result.offerId,
      autoRenewing: result.autoRenewing,
      testPurchase: result.testPurchase,
      expiryTime: result.expiryTimeMillis ? admin.firestore.Timestamp.fromMillis(result.expiryTimeMillis) : null,
      updatedAt: now,
    },
    { merge: true },
  );

  return {
    active: result.active,
    state: result.state,
    basePlanId: result.basePlanId,
    expiryTimeMillis: result.expiryTimeMillis,
  };
});

function requireUid(request) {
  const uid = request.auth && request.auth.uid;
  if (!uid) {
    throw new HttpsError("unauthenticated", "Masuk dengan akun Google terlebih dahulu.");
  }
  return uid;
}

exports.verifyCreditPurchase = onCall({ enforceAppCheck: true }, async (request) => {
  const uid = requireUid(request);
  const purchaseToken = String((request.data && request.data.purchaseToken) || "");
  const productId = String((request.data && request.data.productId) || "");
  if (!purchaseToken || !CREDIT_PACKS[productId]) {
    throw new HttpsError("invalid-argument", "Data pembelian kredit tidak lengkap.");
  }

  let purchase;
  try {
    const api = await publisher();
    const res = await api.purchases.products.get({ packageName: PACKAGE_NAME, productId, token: purchaseToken });
    purchase = res.data;
  } catch (err) {
    logger.error("products.get failed", { code: err.code, message: err.message });
    if (err.code === 400 || err.code === 404 || err.code === 410) {
      throw new HttpsError("not-found", "Pembelian tidak ditemukan di Google Play.");
    }
    throw new HttpsError("unavailable", "Google Play belum bisa diperiksa. Coba lagi nanti.");
  }

  const result = evaluateCreditPurchase(purchase, productId);
  if (result.obfuscatedAccountId && result.obfuscatedAccountId !== accountIdFor(uid)) {
    throw new HttpsError("permission-denied", "Pembelian ini dibuat dari akun lain.");
  }
  if (!result.paid) {
    throw new HttpsError("failed-precondition", result.pending ? "Pembayaran masih diproses." : "Pembelian dibatalkan.");
  }

  const db = admin.firestore();
  const tokenRef = db.collection("purchaseTokens").doc(tokenKey(purchaseToken));
  const creditRef = db.collection("credits").doc(uid);
  const now = admin.firestore.FieldValue.serverTimestamp();

  // Transaksi: kredit hanya ditambahkan sekali walau fungsi dipanggil berulang untuk token yang sama.
  const balance = await db.runTransaction(async (tx) => {
    const tokenDoc = await tx.get(tokenRef);
    const creditDoc = await tx.get(creditRef);
    const current = (creditDoc.exists && Number(creditDoc.get("balance"))) || 0;
    if (tokenDoc.exists) {
      if (tokenDoc.get("uid") !== uid) {
        throw new HttpsError("permission-denied", "Pembelian ini sudah terhubung ke akun lain.");
      }
      if (tokenDoc.get("granted") === true) return current;
    }
    tx.set(tokenRef, { uid, productId, granted: true, credits: result.credits, updatedAt: now }, { merge: true });
    tx.set(creditRef, { balance: current + result.credits, updatedAt: now }, { merge: true });
    return current + result.credits;
  });

  return { balance, granted: result.credits };
});

exports.useCredit = onCall({ enforceAppCheck: true }, async (request) => {
  const uid = requireUid(request);
  const db = admin.firestore();
  const creditRef = db.collection("credits").doc(uid);
  const balance = await db.runTransaction(async (tx) => {
    const doc = await tx.get(creditRef);
    const current = (doc.exists && Number(doc.get("balance"))) || 0;
    if (current <= 0) {
      throw new HttpsError("failed-precondition", "Kredit habis.");
    }
    tx.set(creditRef, { balance: current - 1, updatedAt: admin.firestore.FieldValue.serverTimestamp() }, { merge: true });
    return current - 1;
  });
  return { balance };
});

exports.redeemPromoCode = onCall({ enforceAppCheck: true }, async (request) => {
  const uid = requireUid(request);
  const code = normalizePromoCode(request.data && request.data.code);
  if (!code) {
    throw new HttpsError("invalid-argument", "Format kode promo tidak sah.");
  }
  const db = admin.firestore();
  const promoRef = db.collection("promoCodes").doc(code);
  const redemptionRef = promoRef.collection("redemptions").doc(uid);
  const creditRef = db.collection("credits").doc(uid);
  const now = admin.firestore.FieldValue.serverTimestamp();

  return db.runTransaction(async (tx) => {
    const promoDoc = await tx.get(promoRef);
    const redemption = await tx.get(redemptionRef);
    const creditDoc = await tx.get(creditRef);
    const promo = promoDoc.exists ? promoDoc.data() : null;
    const expiresAt = promo && promo.expiresAt && promo.expiresAt.toMillis ? promo.expiresAt.toMillis() : null;
    const reason = promoRejection(promo && { ...promo, expiresAt }, Date.now());
    if (reason) throw new HttpsError("failed-precondition", reason);
    if (redemption.exists) throw new HttpsError("already-exists", "Kode ini sudah pernah Anda pakai.");

    const credits = Math.floor(Number(promo.credits));
    const balance = ((creditDoc.exists && Number(creditDoc.get("balance"))) || 0) + credits;
    tx.set(redemptionRef, { credits, redeemedAt: now });
    tx.update(promoRef, { uses: admin.firestore.FieldValue.increment(1) });
    tx.set(creditRef, { balance, updatedAt: now }, { merge: true });
    return { credits, balance };
  });
});

/**
 * deleteAccount: menghapus akun dan semua data pengguna (kewajiban Google Play untuk aplikasi
 * yang memakai login). Langganan Google Play TIDAK ikut berhenti; pengguna diberi tahu untuk
 * membatalkannya di Google Play.
 */
exports.deleteAccount = onCall({ enforceAppCheck: true }, async (request) => {
  const uid = requireUid(request);
  const db = admin.firestore();
  await db.recursiveDelete(db.collection("users").doc(uid));
  await db.collection("credits").doc(uid).delete();
  await db.collection("entitlements").doc(uid).delete();
  await admin.auth().deleteUser(uid);
  logger.info("account deleted", { uid });
  return { deleted: true };
});
