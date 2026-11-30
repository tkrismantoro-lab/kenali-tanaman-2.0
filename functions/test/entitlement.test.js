"use strict";
const test = require("node:test");
const assert = require("node:assert");
const { evaluateSubscription, accountIdFor } = require("../entitlement");

const now = Date.parse("2026-12-01T00:00:00Z");
const sub = (state, expiry, extra = {}) => ({
  subscriptionState: state,
  acknowledgementState: "ACKNOWLEDGEMENT_STATE_PENDING",
  externalAccountIdentifiers: { obfuscatedExternalAccountId: accountIdFor("uid-1") },
  lineItems: [{ productId: "premium", expiryTime: expiry, offerDetails: { basePlanId: "bulanan", offerId: "coba-gratis-7-hari" },
    autoRenewingPlan: { autoRenewEnabled: true } }],
  ...extra,
});

test("active subscription grants premium", () => {
  const r = evaluateSubscription(sub("SUBSCRIPTION_STATE_ACTIVE", "2026-12-08T00:00:00Z"), "premium", now);
  assert.equal(r.active, true);
  assert.equal(r.basePlanId, "bulanan");
  assert.equal(r.needsAcknowledge, true);
  assert.equal(r.obfuscatedAccountId, accountIdFor("uid-1"));
});

test("canceled but not yet expired keeps premium until expiry", () => {
  assert.equal(evaluateSubscription(sub("SUBSCRIPTION_STATE_CANCELED", "2026-12-05T00:00:00Z"), "premium", now).active, true);
  assert.equal(evaluateSubscription(sub("SUBSCRIPTION_STATE_CANCELED", "2026-11-30T00:00:00Z"), "premium", now).active, false);
});

test("expired, on hold, pending and other products give no premium", () => {
  for (const s of ["SUBSCRIPTION_STATE_EXPIRED", "SUBSCRIPTION_STATE_ON_HOLD", "SUBSCRIPTION_STATE_PENDING", "SUBSCRIPTION_STATE_PAUSED"]) {
    assert.equal(evaluateSubscription(sub(s, "2026-12-08T00:00:00Z"), "premium", now).active, false, s);
  }
  assert.equal(evaluateSubscription(sub("SUBSCRIPTION_STATE_ACTIVE", "2026-12-08T00:00:00Z"), "other", now).active, false);
});

const { evaluateCreditPurchase } = require("../entitlement");

test("paid credit purchase grants pack credits times quantity", () => {
  const r = evaluateCreditPurchase({ purchaseState: 0, consumptionState: 0, quantity: 2, obfuscatedExternalAccountId: "x" }, "kredit_40");
  assert.equal(r.paid, true);
  assert.equal(r.credits, 80);
  assert.equal(r.obfuscatedAccountId, "x");
});

test("pending, canceled or unknown products grant nothing", () => {
  assert.equal(evaluateCreditPurchase({ purchaseState: 2 }, "kredit_15").credits, 0);
  assert.equal(evaluateCreditPurchase({ purchaseState: 2 }, "kredit_15").pending, true);
  assert.equal(evaluateCreditPurchase({ purchaseState: 1 }, "kredit_15").credits, 0);
  assert.equal(evaluateCreditPurchase({ purchaseState: 0 }, "kredit_999").credits, 0);
});

const { normalizePromoCode, promoRejection } = require("../entitlement");

test("promo codes are normalised and validated", () => {
  assert.equal(normalizePromoCode("  sahabat kebun "), "SAHABATKEBUN");
  assert.equal(normalizePromoCode("ab"), null);
  assert.equal(normalizePromoCode("kode!"), null);
});

test("promo rejection rules", () => {
  const ok = { active: true, credits: 10, maxUses: 100, uses: 5, expiresAt: null };
  assert.equal(promoRejection(ok, now), null);
  assert.match(promoRejection({ ...ok, active: false }, now), /tidak aktif/);
  assert.match(promoRejection({ ...ok, uses: 100 }, now), /habis/);
  assert.match(promoRejection({ ...ok, expiresAt: now - 1 }, now), /kedaluwarsa/);
  assert.equal(promoRejection({ ...ok, maxUses: 0, uses: 9999 }, now), null);
  assert.match(promoRejection(null, now), /tidak ditemukan/);
});
