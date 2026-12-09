import assert from "node:assert/strict";
import { once } from "node:events";
import { readFile } from "node:fs/promises";
import { test } from "node:test";
import express from "express";
import { createPreventionRouter } from "../src/routes/prevention.js";

async function startTestServer({ packPath } = {}) {
  const warnings = [];
  const app = express();
  app.use(express.json());
  app.use("/v1/prevention", createPreventionRouter({
    packPath,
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
    warnings
  };
}

test("GET /v1/prevention/pack returns pack with sha256, schemaVersion, ETag, Cache-Control, and 304", async () => {
  const expectedPack = JSON.parse(
    await readFile(new URL("../../shared-data/viim-prevention-pack-v1.json", import.meta.url), "utf8")
  );
  const { server, baseUrl } = await startTestServer();

  try {
    const response = await fetch(`${baseUrl}/v1/prevention/pack`);
    assert.equal(response.status, 200);
    assert.equal(response.headers.get("cache-control"), "public, max-age=3600");
    assert.equal(response.headers.get("etag"), `"${expectedPack.sha256}"`);

    const body = await response.json();
    assert.equal(body.schemaVersion, expectedPack.schema_version);
    assert.equal(body.sha256, expectedPack.sha256);
    assert.deepEqual(body.countries, ["BF", "CA"]);
    assert.equal(body.pack.zones.length, 40);
    assert.deepEqual(body.pack, expectedPack);

    const notModified = await fetch(`${baseUrl}/v1/prevention/pack`, {
      headers: {
        "If-None-Match": `"${expectedPack.sha256}"`
      }
    });
    assert.equal(notModified.status, 304);
    assert.equal(notModified.headers.get("etag"), `"${expectedPack.sha256}"`);
    assert.equal(notModified.headers.get("cache-control"), "public, max-age=3600");
  } finally {
    server.close();
  }
});

test("GET /v1/prevention/zones?country=BF&vehicle=moto returns 18 BF zones with moto active cues", async () => {
  const { server, baseUrl } = await startTestServer();

  try {
    const response = await fetch(`${baseUrl}/v1/prevention/zones?country=BF&vehicle=moto`);
    assert.equal(response.status, 200);
    assert.equal(response.headers.get("cache-control"), "public, max-age=3600");

    const body = await response.json();
    assert.equal(body.schemaVersion, "viim-prevention-pack-v1");
    assert.equal(body.country, "BF");
    assert.equal(body.vehicle, "moto");
    assert.ok(body.geofencePolicy);
    assert.ok(body.clientAlertBudget);
    assert.ok(body.contextBriefings);
    assert.equal(body.zones.length, 18);

    for (const zone of body.zones) {
      assert.equal(zone.country, "BF");
      assert.equal(zone.active_tip, zone.moto_tip);
      assert.equal(zone.active_voice_cue, zone.voice_cue_moto);
    }
  } finally {
    server.close();
  }
});

test("GET /v1/prevention/zones?country=CA&vehicle=voiture returns 22 CA zones with car active cues", async () => {
  const { server, baseUrl } = await startTestServer();

  try {
    const response = await fetch(`${baseUrl}/v1/prevention/zones?country=CA&vehicle=voiture`);
    assert.equal(response.status, 200);

    const body = await response.json();
    assert.equal(body.country, "CA");
    assert.equal(body.vehicle, "voiture");
    assert.equal(body.zones.length, 22);

    for (const zone of body.zones) {
      assert.equal(zone.country, "CA");
      assert.equal(zone.active_tip, zone.car_tip);
      assert.equal(zone.active_voice_cue, zone.voice_cue_car);
    }
  } finally {
    server.close();
  }
});

test("GET /v1/prevention/zones defaults to all 40 zones and voiture vehicle, and maps velo to car cues", async () => {
  const { server, baseUrl } = await startTestServer();

  try {
    const defaultResponse = await fetch(`${baseUrl}/v1/prevention/zones`);
    assert.equal(defaultResponse.status, 200);
    const defaultBody = await defaultResponse.json();
    assert.equal(defaultBody.country, null);
    assert.equal(defaultBody.vehicle, "voiture");
    assert.equal(defaultBody.zones.length, 40);

    const veloResponse = await fetch(`${baseUrl}/v1/prevention/zones?vehicle=velo`);
    assert.equal(veloResponse.status, 200);
    const veloBody = await veloResponse.json();
    assert.equal(veloBody.vehicle, "velo");
    assert.equal(veloBody.zones.length, 40);
    assert.equal(veloBody.zones[0].active_tip, veloBody.zones[0].car_tip);
    assert.equal(veloBody.zones[0].active_voice_cue, veloBody.zones[0].voice_cue_car);
  } finally {
    server.close();
  }
});

test("GET /v1/prevention/zones returns 400 for unsupported country or vehicle", async () => {
  const { server, baseUrl } = await startTestServer();

  try {
    for (const query of ["country=FR", "country=", "country=US"]) {
      const response = await fetch(`${baseUrl}/v1/prevention/zones?${query}`);
      const body = await response.json();
      assert.equal(response.status, 400, `expected 400 for ${query}`);
      assert.equal(body.error, "invalid_country");
    }

    for (const query of ["vehicle=camion", "vehicle=", "vehicle=bus"]) {
      const response = await fetch(`${baseUrl}/v1/prevention/zones?${query}`);
      const body = await response.json();
      assert.equal(response.status, 400, `expected 400 for ${query}`);
      assert.equal(body.error, "invalid_vehicle");
    }
  } finally {
    server.close();
  }
});

test("GET /v1/prevention/pack returns 503 when pack file is unavailable", async () => {
  const { server, baseUrl } = await startTestServer({
    packPath: "/nonexistent/viim-prevention-pack-v1.json"
  });

  try {
    const response = await fetch(`${baseUrl}/v1/prevention/pack`);
    const body = await response.json();
    assert.equal(response.status, 503);
    assert.equal(body.error, "prevention_pack_unavailable");
  } finally {
    server.close();
  }
});
