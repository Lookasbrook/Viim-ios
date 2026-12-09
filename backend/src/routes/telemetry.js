import { Router } from "express";
import { randomUUID } from "node:crypto";
import { readFileSync } from "node:fs";
import { readFile } from "node:fs/promises";
import { fileURLToPath } from "node:url";
import { createTelemetryStore } from "../services/telemetryStore.js";

export const DEFAULT_MODEL_BUNDLE_PATH = fileURLToPath(
  new URL("../../../shared-data/viim-vnext-models-v1.json", import.meta.url)
);

const DEFAULT_COLLISION_FEATURE_NAMES = [
  "peak_total_g",
  "peak_horiz_g",
  "peak_vert_g",
  "horiz_to_vert_ratio",
  "filtered_peak_total_g",
  "filtered_peak_horiz_g",
  "pulse_width_2g_ms",
  "pulse_width_3g_ms",
  "delta_v_imu_150ms",
  "delta_v_imu_300ms",
  "impact_energy_g2s",
  "slide_energy_g2s",
  "jerk_to_impulse_ratio",
  "pre_freefall_ms",
  "min_total_accel_pre_g",
  "peak_gyro_rads",
  "gyro_energy_1s",
  "gravity_tilt_change_deg",
  "post_stillness_acc_rms",
  "post_stillness_gyro_rms",
  "post_to_pre_motion_ratio",
  "pre_speed_kmh",
  "post_speed_kmh",
  "conservative_speed_loss_kmh",
  "speed_loss_ratio",
  "gps_dropout_post"
];

const PLATFORMS = new Set(["ios", "android"]);
const VEHICLE_TYPES = new Set(["moto", "voiture", "velo"]);
const SEVERITY_TIERS = new Set(["ignored", "review", "critical"]);
const REVIEW_LABELS = new Set([
  "noUnusualEvent",
  "hardBraking",
  "roadImpact",
  "phoneMovement",
  "realCollision",
  "uncertain"
]);

const FORBIDDEN_PII_KEYS = new Set([
  "latitude",
  "longitude",
  "lat",
  "lon",
  "lng",
  "coordinates",
  "location",
  "phone",
  "phonenumber",
  "phone_number",
  "phonee164",
  "phone_e164",
  "name",
  "drivername",
  "driver_name",
  "firstname",
  "first_name",
  "lastname",
  "last_name",
  "cnib",
  "email"
]);

function loadDefaultFeatureNames() {
  try {
    const raw = readFileSync(DEFAULT_MODEL_BUNDLE_PATH, "utf8");
    const parsed = JSON.parse(raw);
    const names = parsed?.car_collision_model?.feature_names;
    if (Array.isArray(names) && names.length === 26 && names.every((n) => typeof n === "string")) {
      return names;
    }
  } catch {
    // Fall back to canonical feature list when shared-data is not mounted locally.
  }
  return DEFAULT_COLLISION_FEATURE_NAMES;
}

export const COLLISION_FEATURE_NAMES = Object.freeze(loadDefaultFeatureNames());

function isPlainObject(value) {
  return Boolean(value) && typeof value === "object" && !Array.isArray(value);
}

/**
 * Recursively detects any PII or geographic location key anywhere in the payload.
 */
export function containsPiiOrLocation(value, seen = new Set()) {
  if (!value || typeof value !== "object") {
    return false;
  }
  if (seen.has(value)) {
    return false;
  }
  seen.add(value);

  if (Array.isArray(value)) {
    return value.some((item) => containsPiiOrLocation(item, seen));
  }

  for (const [key, nested] of Object.entries(value)) {
    if (FORBIDDEN_PII_KEYS.has(key.toLowerCase())) {
      return true;
    }
    if (containsPiiOrLocation(nested, seen)) {
      return true;
    }
  }

  return false;
}

function cleanNonEmptyString(value, maxLength) {
  if (typeof value !== "string") {
    return null;
  }
  const trimmed = value.trim();
  if (!trimmed || trimmed.length > maxLength) {
    return null;
  }
  return trimmed;
}

function parseFeatures(rawFeatures, expectedNames) {
  if (Array.isArray(rawFeatures)) {
    if (rawFeatures.length !== expectedNames.length) {
      return { ok: false, error: "invalid_features" };
    }
    const normalized = {};
    for (let index = 0; index < expectedNames.length; index += 1) {
      const val = rawFeatures[index];
      if (typeof val !== "number" || !Number.isFinite(val)) {
        return { ok: false, error: "invalid_features" };
      }
      normalized[expectedNames[index]] = val;
    }
    return { ok: true, value: normalized };
  }

  if (!isPlainObject(rawFeatures)) {
    return { ok: false, error: "invalid_features" };
  }

  const keys = Object.keys(rawFeatures);
  if (keys.length !== expectedNames.length) {
    return { ok: false, error: "invalid_features" };
  }

  const normalized = {};
  for (const name of expectedNames) {
    if (!Object.hasOwn(rawFeatures, name)) {
      return { ok: false, error: "invalid_features" };
    }
    const val = rawFeatures[name];
    if (typeof val !== "number" || !Number.isFinite(val)) {
      return { ok: false, error: "invalid_features" };
    }
    normalized[name] = val;
  }

  return { ok: true, value: normalized };
}

function parseCollisionShadowPayload(body, expectedFeatureNames) {
  if (!isPlainObject(body)) {
    return { ok: false, error: "invalid_payload" };
  }

  if (containsPiiOrLocation(body)) {
    return { ok: false, error: "pii_not_allowed" };
  }

  if (!PLATFORMS.has(body.platform)) {
    return { ok: false, error: "invalid_platform" };
  }

  const appVersion = cleanNonEmptyString(body.appVersion, 64);
  if (!appVersion) {
    return { ok: false, error: "invalid_app_version" };
  }

  const algorithmVersion = cleanNonEmptyString(body.algorithmVersion, 128);
  if (!algorithmVersion) {
    return { ok: false, error: "invalid_algorithm_version" };
  }

  if (!VEHICLE_TYPES.has(body.vehicleType)) {
    return { ok: false, error: "invalid_vehicle_type" };
  }

  if (typeof body.predictedProb !== "number" || !Number.isFinite(body.predictedProb) ||
      body.predictedProb < 0 || body.predictedProb > 1) {
    return { ok: false, error: "invalid_predicted_prob" };
  }

  if (!SEVERITY_TIERS.has(body.severityTier)) {
    return { ok: false, error: "invalid_severity_tier" };
  }

  if (typeof body.gpsDropoutPost !== "boolean") {
    return { ok: false, error: "invalid_gps_dropout_post" };
  }

  let reviewLabel = null;
  if (body.reviewLabel !== undefined && body.reviewLabel !== null) {
    if (typeof body.reviewLabel !== "string" || !REVIEW_LABELS.has(body.reviewLabel)) {
      return { ok: false, error: "invalid_review_label" };
    }
    reviewLabel = body.reviewLabel;
  }

  const features = parseFeatures(body.features, expectedFeatureNames);
  if (!features.ok) {
    return features;
  }

  return {
    ok: true,
    value: {
      platform: body.platform,
      appVersion,
      algorithmVersion,
      vehicleType: body.vehicleType,
      predictedProb: body.predictedProb,
      severityTier: body.severityTier,
      gpsDropoutPost: body.gpsDropoutPost,
      reviewLabel,
      features: features.value
    }
  };
}

/**
 * Router mounted at /v1/telemetry for privacy-preserving shadow telemetry ingestion.
 */
export function createTelemetryRouter({
  store = createTelemetryStore(),
  logger = console,
  featureNames = COLLISION_FEATURE_NAMES
} = {}) {
  const router = Router();

  router.post("/collision-shadow", async (request, response) => {
    const parsed = parseCollisionShadowPayload(request.body, featureNames);
    if (!parsed.ok) {
      return response.status(422).json({ error: parsed.error });
    }

    const id = randomUUID();
    try {
      await store.createCollisionShadow({
        id,
        ...parsed.value
      });
    } catch (error) {
      logger.warn("telemetry.collision_shadow.store_failed", {
        error: error?.message ?? "store_error"
      });
      return response.status(503).json({ error: "telemetry_store_unavailable" });
    }

    return response.status(201).json({ id, stored: true });
  });

  return router;
}

/**
 * Router mounted at /v1/config for serving the versioned V-Next algorithm bundle.
 */
export function createConfigRouter({
  bundlePath = DEFAULT_MODEL_BUNDLE_PATH,
  killSwitch = { ios: false, android: false },
  logger = console
} = {}) {
  const router = Router();
  let cachedPayload = null;

  async function loadConfigPayload() {
    if (cachedPayload) {
      return cachedPayload;
    }

    const raw = await readFile(bundlePath, "utf8");
    const bundle = JSON.parse(raw);
    const schemaVersion = cleanNonEmptyString(bundle?.schema_version, 128);
    const sha256 = cleanNonEmptyString(bundle?.sha256, 128);

    if (!schemaVersion || !sha256) {
      throw new Error("invalid_algorithm_bundle");
    }

    cachedPayload = {
      schemaVersion,
      sha256,
      killSwitch: {
        ios: Boolean(killSwitch?.ios),
        android: Boolean(killSwitch?.android)
      },
      bundle
    };
    return cachedPayload;
  }

  router.get("/algorithms", async (request, response) => {
    try {
      const payload = await loadConfigPayload();
      const etag = `"${payload.sha256}"`;

      response.set("ETag", etag);
      response.set("Cache-Control", "public, max-age=300");

      if (request.headers["if-none-match"] === etag) {
        return response.status(304).end();
      }

      return response.status(200).json(payload);
    } catch (error) {
      logger.warn("config.algorithms.load_failed", {
        error: error?.message ?? "load_error"
      });
      return response.status(503).json({ error: "algorithm_config_unavailable" });
    }
  });

  return router;
}
