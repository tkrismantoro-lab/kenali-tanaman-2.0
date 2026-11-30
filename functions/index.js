"use strict";

/**
 * Cloud Functions Kenali Tanaman.
 *
 * verifyPlaySubscription: aplikasi mengirim token pembelian Google Play; fungsi ini menanyakan
 * statusnya langsung ke Google Play Developer API, lalu menulis hak akses premium ke
 * Firestore `entitlements/{uid}`. Aplikasi hanya boleh MEMBACA dokumen itu (lihat firestore.rules),
 * jadi status premium tidak bisa dipalsukan dari HP.
 */

const { onCall, HttpsError } = require("firebase-functions/v2/https");
const { setGlobalOptions } = require("firebase-functions/v2");
const logger = require("firebase-functions/logger");
const admin = require("firebase-admin");
const { google } = require("googleapis");
const { accountIdFor, tokenKey, evaluateSubscription } = require("./entitlement");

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
