import assert from "node:assert/strict";
import { once } from "node:events";
import { test } from "node:test";
import express from "express";
import { createAppConfigRouter } from "../src/routes/appConfig.js";

async function startTestServer({ env = {} } = {}) {
  const warnings = [];
  const app = express();
  app.use("/v1/app-config", createAppConfigRouter({
    env,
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

test("GET /v1/app-config returns enabled sponsored config with BF and CA default items", async () => {
  const { server, baseUrl } = await startTestServer({ env: {} });

  try {
    const response = await fetch(`${baseUrl}/v1/app-config`);
    assert.equal(response.status, 200);
    assert.equal(response.headers.get("cache-control"), "public, max-age=300");

    const body = await response.json();
    assert.equal(body.sponsored.enabled, true);
    assert.deepEqual(body.sponsored.placements, ["prevention", "conduite"]);
    assert.equal(body.sponsored.items.length, 2);

    const regions = body.sponsored.items.map((item) => item.region);
    assert.deepEqual(regions, ["BF", "CA"]);

    for (const item of body.sponsored.items) {
      for (const key of ["id", "region", "placement", "title", "body", "partner", "ctaLabel", "ctaUrl", "validUntil"]) {
        assert.equal(typeof item[key], "string");
        assert.ok(item[key].length > 0);
      }
    }
  } finally {
    server.close();
  }
});

test("GET /v1/app-config disables sponsored placements when VIIM_SPONSORED_ENABLED=false", async () => {
  const { server, baseUrl } = await startTestServer({
    env: { VIIM_SPONSORED_ENABLED: "false" }
  });

  try {
    const response = await fetch(`${baseUrl}/v1/app-config`);
    assert.equal(response.status, 200);
    const body = await response.json();
    assert.deepEqual(body, {
      sponsored: {
        enabled: false,
        placements: ["prevention", "conduite"],
        items: []
      }
    });
  } finally {
    server.close();
  }
});

test("GET /v1/app-config filters items by region and placement", async () => {
  const { server, baseUrl } = await startTestServer({
    env: { VIIM_SPONSORED_ENABLED: "true" }
  });

  try {
    const bfResponse = await fetch(`${baseUrl}/v1/app-config?region=bf`);
    const bfBody = await bfResponse.json();
    assert.equal(bfBody.sponsored.items.length, 1);
    assert.equal(bfBody.sponsored.items[0].region, "BF");

    const conduiteResponse = await fetch(`${baseUrl}/v1/app-config?placement=conduite`);
    const conduiteBody = await conduiteResponse.json();
    assert.equal(conduiteBody.sponsored.items.length, 1);
    assert.equal(conduiteBody.sponsored.items[0].region, "CA");
    assert.equal(conduiteBody.sponsored.items[0].placement, "conduite");

    const emptyResponse = await fetch(`${baseUrl}/v1/app-config?region=BF&placement=conduite`);
    const emptyBody = await emptyResponse.json();
    assert.equal(emptyBody.sponsored.items.length, 0);
  } finally {
    server.close();
  }
});

test("GET /v1/app-config supports VIIM_SPONSORED_ITEMS_JSON override and falls back on invalid JSON", async () => {
  const customItems = [
    {
      id: "custom-all-1",
      region: "ALL",
      placement: "prevention",
      title: "Offre personnalisée",
      body: "Contrôle sécurité deux-roues.",
      partner: "Partenaire Test",
      ctaLabel: "Ouvrir",
      ctaUrl: "https://example.com/offer",
      validUntil: "2027-01-01T00:00:00Z"
    }
  ];

  const overrideServer = await startTestServer({
    env: {
      VIIM_SPONSORED_ENABLED: "true",
      VIIM_SPONSORED_ITEMS_JSON: JSON.stringify(customItems)
    }
  });

  try {
    const response = await fetch(`${overrideServer.baseUrl}/v1/app-config?region=BF`);
    assert.equal(response.status, 200);
    const body = await response.json();
    assert.deepEqual(body.sponsored.items, customItems);
  } finally {
    overrideServer.server.close();
  }

  const invalidServer = await startTestServer({
    env: {
      VIIM_SPONSORED_ENABLED: "true",
      VIIM_SPONSORED_ITEMS_JSON: "{broken json"
    }
  });

  try {
    const response = await fetch(`${invalidServer.baseUrl}/v1/app-config`);
    assert.equal(response.status, 200);
    const body = await response.json();
    assert.equal(body.sponsored.items.length, 2);
    assert.ok(invalidServer.warnings.some((entry) => entry.event === "app_config.sponsored_items_invalid"));
  } finally {
    invalidServer.server.close();
  }
});
