import { Router } from "express";
import { readFile } from "node:fs/promises";
import { fileURLToPath } from "node:url";

export const DEFAULT_PREVENTION_PACK_PATH = fileURLToPath(
  new URL("../../../shared-data/viim-prevention-pack-v1.json", import.meta.url)
);

const SUPPORTED_COUNTRIES = new Set(["BF", "CA"]);
const SUPPORTED_VEHICLES = new Set(["moto", "voiture", "velo"]);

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

function parseCountryQuery(rawCountry) {
  if (rawCountry === undefined) {
    return { ok: true, value: null };
  }
  if (typeof rawCountry !== "string") {
    return { ok: false, error: "invalid_country" };
  }
  const normalized = rawCountry.trim().toUpperCase();
  if (!SUPPORTED_COUNTRIES.has(normalized)) {
    return { ok: false, error: "invalid_country" };
  }
  return { ok: true, value: normalized };
}

function parseVehicleQuery(rawVehicle) {
  if (rawVehicle === undefined) {
    return { ok: true, value: "voiture" };
  }
  if (typeof rawVehicle !== "string") {
    return { ok: false, error: "invalid_vehicle" };
  }
  const normalized = rawVehicle.trim().toLowerCase();
  if (!SUPPORTED_VEHICLES.has(normalized)) {
    return { ok: false, error: "invalid_vehicle" };
  }
  return { ok: true, value: normalized };
}

function withActiveCue(zone, vehicle) {
  const isMoto = vehicle === "moto";
  return {
    ...zone,
    active_tip: isMoto ? zone.moto_tip : zone.car_tip,
    active_voice_cue: isMoto ? zone.voice_cue_moto : zone.voice_cue_car
  };
}

/**
 * Router mounted at /v1/prevention for serving offline road-safety zones and tips.
 */
export function createPreventionRouter({
  packPath = DEFAULT_PREVENTION_PACK_PATH,
  logger = console
} = {}) {
  const router = Router();
  let cachedPack = null;

  async function loadPack() {
    if (cachedPack) {
      return cachedPack;
    }

    const raw = await readFile(packPath, "utf8");
    const pack = JSON.parse(raw);
    const schemaVersion = cleanNonEmptyString(pack?.schema_version, 128);
    const sha256 = cleanNonEmptyString(pack?.sha256, 128);

    if (!schemaVersion || !sha256 || !Array.isArray(pack?.countries) || !Array.isArray(pack?.zones)) {
      throw new Error("invalid_prevention_pack");
    }

    cachedPack = {
      schemaVersion,
      sha256,
      pack
    };
    return cachedPack;
  }

  router.get("/pack", async (request, response) => {
    try {
      const { schemaVersion, sha256, pack } = await loadPack();
      const etag = `"${sha256}"`;

      response.set("ETag", etag);
      response.set("Cache-Control", "public, max-age=3600");

      if (request.headers["if-none-match"] === etag) {
        return response.status(304).end();
      }

      return response.status(200).json({
        schemaVersion,
        sha256,
        countries: pack.countries,
        pack
      });
    } catch (error) {
      logger.warn("prevention.pack.load_failed", {
        error: error?.message ?? "load_error"
      });
      return response.status(503).json({ error: "prevention_pack_unavailable" });
    }
  });

  router.get("/zones", async (request, response) => {
    const countryResult = parseCountryQuery(request.query.country);
    if (!countryResult.ok) {
      return response.status(400).json({ error: countryResult.error });
    }

    const vehicleResult = parseVehicleQuery(request.query.vehicle);
    if (!vehicleResult.ok) {
      return response.status(400).json({ error: vehicleResult.error });
    }

    try {
      const { schemaVersion, sha256, pack } = await loadPack();
      const country = countryResult.value;
      const vehicle = vehicleResult.value;
      const filteredZones = (country
        ? pack.zones.filter((zone) => zone.country === country)
        : pack.zones
      ).map((zone) => withActiveCue(zone, vehicle));

      response.set("Cache-Control", "public, max-age=3600");
      return response.status(200).json({
        schemaVersion,
        sha256,
        country,
        vehicle,
        geofencePolicy: pack.geofence_policy,
        clientAlertBudget: pack.client_alert_budget_recommendation,
        contextBriefings: pack.context_briefings,
        zones: filteredZones
      });
    } catch (error) {
      logger.warn("prevention.zones.load_failed", {
        error: error?.message ?? "load_error"
      });
      return response.status(503).json({ error: "prevention_pack_unavailable" });
    }
  });

  return router;
}
