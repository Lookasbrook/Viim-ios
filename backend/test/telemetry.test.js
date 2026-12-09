import assert from "node:assert/strict";
import { once } from "node:events";
import { readFile } from "node:fs/promises";
import { test } from "node:test";
import express from "express";
import { runMigrations } from "../src/db/migrate.js";
import {
  COLLISION_FEATURE_NAMES,
  createConfigRouter,
  createTelemetryRouter
} from "../src/routes/telemetry.js";
import {
  createMemoryTelemetryStore,
  createTelemetryStore
} from "../src/services/telemetryStore.js";

const uuidPattern = /^[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;

function buildValidFeaturesObject() {
  return Object.fromEntries(
    COLLISION_FEATURE_NAMES.map((name, index) => [name, Number((index * 0.25 + 0.1).toFixed(4))])
  );
}

function buildValidTelemetryPayload(overrides = {}) {
  return {
    platform: "ios",
    appVersion: "2.4.0",
    algorithmVersion: "viim-vnext-2026-colab-v1",
    vehicleType: "voiture",
    predictedProb: 0.72,
    severityTier: "review",
    gpsDropoutPost: false,
    features: buildValidFeaturesObject(),
    ...overrides
  };
}

async function startTestServer({
  store = createMemoryTelemetryStore(),
  killSwitch
} = {}) {
  const warnings = [];
  const app = express();
  app.use(express.json());
  app.use("/v1/telemetry", createTelemetryRouter({
    store,
    logger: {
      info() {},
      warn(event, detail) {
        warnings.push({ event, detail });
      }
    }
  }));
  app.use("/v1/config", createConfigRouter({
    killSwitch,
    logger: {
      info() {},
      warn(event, detail) {
        warnings.push({ event, detail });
      }
    }
  }));

  const server = app.listen(0, "127.0.0.1");
  await once(server, "listening");

  const address = server.address();
  return {
    server,
    baseUrl: `http://127.0.0.1:${address.port}`,
    store,
    warnings
  };
}

test("POST /v1/telemetry/collision-shadow stores valid telemetry with 26 named features", async () => {
  const { server, baseUrl, store } = await startTestServer();

  try {
    const payload = buildValidTelemetryPayload({
      reviewLabel: "hardBraking"
    });
    const response = await fetch(`${baseUrl}/v1/telemetry/collision-shadow`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(payload)
    });

    assert.equal(response.status, 201);
    const body = await response.json();
    assert.match(body.id, uuidPattern);
    assert.equal(body.stored, true);

    const stored = await store.findCollisionShadowById(body.id);
    assert.ok(stored);
    assert.equal(stored.platform, "ios");
    assert.equal(stored.appVersion, "2.4.0");
    assert.equal(stored.algorithmVersion, "viim-vnext-2026-colab-v1");
    assert.equal(stored.vehicleType, "voiture");
    assert.equal(stored.predictedProb, 0.72);
    assert.equal(stored.severityTier, "review");
    assert.equal(stored.gpsDropoutPost, false);
    assert.equal(stored.reviewLabel, "hardBraking");
    assert.deepEqual(Object.keys(stored.features), COLLISION_FEATURE_NAMES);
  } finally {
    server.close();
  }
});

test("POST /v1/telemetry/collision-shadow accepts 26-element numeric feature array and optional reviewLabel", async () => {
  const { server, baseUrl, store } = await startTestServer();

  try {
    const payload = buildValidTelemetryPayload({
      platform: "android",
      vehicleType: "moto",
      severityTier: "critical",
      gpsDropoutPost: true,
      features: COLLISION_FEATURE_NAMES.map((_, index) => index + 0.5)
    });
    const response = await fetch(`${baseUrl}/v1/telemetry/collision-shadow`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(payload)
    });

    assert.equal(response.status, 201);
    const body = await response.json();
    assert.equal(body.stored, true);

    const stored = await store.findCollisionShadowById(body.id);
    assert.equal(stored.reviewLabel, null);
    assert.equal(stored.gpsDropoutPost, true);
    assert.equal(stored.features.peak_total_g, 0.5);
    assert.equal(stored.features.gps_dropout_post, 25.5);
  } finally {
    server.close();
  }
});

test("POST /v1/telemetry/collision-shadow rejects PII and location keys anywhere in payload with 422", async () => {
  const { server, baseUrl, store } = await startTestServer();

  const piiPayloads = [
    buildValidTelemetryPayload({ latitude: 12.3714 }),
    buildValidTelemetryPayload({ longitude: -1.5197 }),
    buildValidTelemetryPayload({ lat: 12.3714, lon: -1.5197 }),
    buildValidTelemetryPayload({ lng: -1.5197 }),
    buildValidTelemetryPayload({ coordinates: [12.3714, -1.5197] }),
    buildValidTelemetryPayload({ location: { lat: 12.3714, lon: -1.5197 } }),
    buildValidTelemetryPayload({ phone: "+22670000000" }),
    buildValidTelemetryPayload({ phoneNumber: "+22670000000" }),
    buildValidTelemetryPayload({ name: "Awa" }),
    buildValidTelemetryPayload({ driverName: "Guy" }),
    buildValidTelemetryPayload({ cnib: "B1234567" }),
    buildValidTelemetryPayload({
      meta: { nested: [{ phoneNumber: "+22670000000" }] }
    }),
    buildValidTelemetryPayload({
      features: { ...buildValidFeaturesObject(), latitude: 12.3714 }
    })
  ];

  try {
    for (const payload of piiPayloads) {
      const response = await fetch(`${baseUrl}/v1/telemetry/collision-shadow`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(payload)
      });

      const body = await response.json();
      assert.equal(response.status, 422);
      assert.equal(body.error, "pii_not_allowed");
    }

    assert.equal(store.records.size, 0);
  } finally {
    server.close();
  }
});

test("POST /v1/telemetry/collision-shadow rejects invalid features and fields", async () => {
  const { server, baseUrl, store } = await startTestServer();

  const missingFeature = buildValidFeaturesObject();
  delete missingFeature.gps_dropout_post;

  const extraFeature = {
    ...buildValidFeaturesObject(),
    extra_feature: 1.0
  };

  const wrongNameFeature = {
    ...missingFeature,
    unknown_feature: 1.0
  };

  const nonNumericFeature = {
    ...buildValidFeaturesObject(),
    peak_total_g: "12.5"
  };

  const invalidCases = [
    { payload: buildValidTelemetryPayload({ features: missingFeature }), error: "invalid_features" },
    { payload: buildValidTelemetryPayload({ features: extraFeature }), error: "invalid_features" },
    { payload: buildValidTelemetryPayload({ features: wrongNameFeature }), error: "invalid_features" },
    { payload: buildValidTelemetryPayload({ features: nonNumericFeature }), error: "invalid_features" },
    { payload: buildValidTelemetryPayload({ features: [1, 2, 3] }), error: "invalid_features" },
    { payload: buildValidTelemetryPayload({ features: null }), error: "invalid_features" },
    { payload: buildValidTelemetryPayload({ platform: "web" }), error: "invalid_platform" },
    { payload: buildValidTelemetryPayload({ vehicleType: "camion" }), error: "invalid_vehicle_type" },
    { payload: buildValidTelemetryPayload({ predictedProb: 1.5 }), error: "invalid_predicted_prob" },
    { payload: buildValidTelemetryPayload({ predictedProb: -0.1 }), error: "invalid_predicted_prob" },
    { payload: buildValidTelemetryPayload({ severityTier: "emergency" }), error: "invalid_severity_tier" },
    { payload: buildValidTelemetryPayload({ gpsDropoutPost: "false" }), error: "invalid_gps_dropout_post" },
    { payload: buildValidTelemetryPayload({ reviewLabel: "unknownLabel" }), error: "invalid_review_label" }
  ];

  try {
    for (const testCase of invalidCases) {
      const response = await fetch(`${baseUrl}/v1/telemetry/collision-shadow`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(testCase.payload)
      });

      const body = await response.json();
      assert.equal(response.status, 422, `expected 422 for ${testCase.error}`);
      assert.equal(body.error, testCase.error);
    }

    assert.equal(store.records.size, 0);
  } finally {
    server.close();
  }
});

test("POST /v1/telemetry/collision-shadow returns 503 when telemetry store fails", async () => {
  const { server, baseUrl } = await startTestServer({
    store: {
      async createCollisionShadow() {
        throw new Error("db_down");
      },
      async findCollisionShadowById() {
        return null;
      }
    }
  });

  try {
    const response = await fetch(`${baseUrl}/v1/telemetry/collision-shadow`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(buildValidTelemetryPayload())
    });

    const body = await response.json();
    assert.equal(response.status, 503);
    assert.equal(body.error, "telemetry_store_unavailable");
  } finally {
    server.close();
  }
});

test("createTelemetryStore persists and retrieves records through PostgreSQL pool", async () => {
  const queries = [];
  const sampleFeatures = buildValidFeaturesObject();
  const store = createTelemetryStore({
    async query(sql, params) {
      queries.push({ sql, params });
      if (sql.includes("SELECT")) {
        return {
          rows: [
            {
              id: params[0],
              received_at: "2026-12-09T00:00:00.000Z",
              platform: "ios",
              app_version: "2.4.0",
              algorithm_version: "viim-vnext-2026-colab-v1",
              vehicle_type: "voiture",
              predicted_prob: 0.72,
              severity_tier: "review",
              gps_dropout_post: false,
              review_label: "uncertain",
              features: sampleFeatures
            }
          ]
        };
      }
      return { rows: [], rowCount: 1 };
    }
  });

  const id = "11111111-1111-4111-8111-111111111111";
  await store.createCollisionShadow({
    id,
    platform: "ios",
    appVersion: "2.4.0",
    algorithmVersion: "viim-vnext-2026-colab-v1",
    vehicleType: "voiture",
    predictedProb: 0.72,
    severityTier: "review",
    gpsDropoutPost: false,
    reviewLabel: "uncertain",
    features: sampleFeatures
  });

  const found = await store.findCollisionShadowById(id);
  assert.equal(queries.length, 2);
  assert.match(queries[0].sql, /INSERT INTO collision_shadow_telemetry/);
  assert.equal(found.id, id);
  assert.equal(found.reviewLabel, "uncertain");
  assert.deepEqual(found.features, sampleFeatures);
});

test("009_algorithm_telemetry migration creates collision_shadow_telemetry table", async () => {
  const queries = [];
  await runMigrations({
    database: {
      async query(sql) {
        queries.push(sql);
      }
    },
    logger: {
      info() {}
    }
  });

  const combinedSql = queries.join("\n");
  assert.match(combinedSql, /CREATE TABLE IF NOT EXISTS collision_shadow_telemetry/);
  assert.match(combinedSql, /gps_dropout_post boolean NOT NULL DEFAULT false/);
});

test("GET /v1/config/algorithms returns model bundle with sha256, schemaVersion, ETag and Cache-Control", async () => {
  const expectedBundle = JSON.parse(
    await readFile(new URL("../../shared-data/viim-vnext-models-v1.json", import.meta.url), "utf8")
  );
  const { server, baseUrl } = await startTestServer();

  try {
    const response = await fetch(`${baseUrl}/v1/config/algorithms`);
    assert.equal(response.status, 200);
    assert.equal(response.headers.get("cache-control"), "public, max-age=300");
    assert.equal(response.headers.get("etag"), `"${expectedBundle.sha256}"`);

    const body = await response.json();
    assert.equal(body.schemaVersion, expectedBundle.schema_version);
    assert.equal(body.sha256, expectedBundle.sha256);
    assert.deepEqual(body.killSwitch, { ios: false, android: false });
    assert.equal(body.bundle.car_collision_model.feature_names.length, 26);
    assert.deepEqual(body.bundle, expectedBundle);

    const notModifiedResponse = await fetch(`${baseUrl}/v1/config/algorithms`, {
      headers: {
        "If-None-Match": `"${expectedBundle.sha256}"`
      }
    });
    assert.equal(notModifiedResponse.status, 304);
    assert.equal(notModifiedResponse.headers.get("etag"), `"${expectedBundle.sha256}"`);
    assert.equal(notModifiedResponse.headers.get("cache-control"), "public, max-age=300");
  } finally {
    server.close();
  }
});
