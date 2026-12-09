import { Router } from "express";

const SPONSORED_PLACEMENTS = ["prevention", "conduite"];

// Aucune offre par défaut : une offre n'est diffusée que si un partenariat réel
// est configuré via VIIM_SPONSORED_ITEMS_JSON (jamais d'annonceur fictif).
const DEFAULT_SPONSORED_ITEMS = Object.freeze([]);

const ITEM_REQUIRED_FIELDS = [
  "id",
  "region",
  "placement",
  "title",
  "body",
  "partner",
  "ctaLabel",
  "ctaUrl",
  "validUntil"
];

function isValidSponsoredItem(item) {
  if (!item || typeof item !== "object" || Array.isArray(item)) {
    return false;
  }
  return ITEM_REQUIRED_FIELDS.every(
    (field) => typeof item[field] === "string" && item[field].trim().length > 0
  );
}

function resolveSponsoredItems(rawOverrideJson, logger) {
  if (typeof rawOverrideJson !== "string" || rawOverrideJson.trim().length === 0) {
    return DEFAULT_SPONSORED_ITEMS;
  }

  try {
    const parsed = JSON.parse(rawOverrideJson);
    if (!Array.isArray(parsed)) {
      throw new Error("sponsored_items_not_array");
    }
    return parsed.filter(isValidSponsoredItem);
  } catch (error) {
    logger.warn("app_config.sponsored_items_invalid", {
      error: error?.message ?? "invalid_json"
    });
    return DEFAULT_SPONSORED_ITEMS;
  }
}

/**
 * Router mounted at /v1/app-config for remote app configuration and sponsored placements.
 */
export function createAppConfigRouter({
  env = process.env,
  logger = console
} = {}) {
  const router = Router();

  router.get("/", (request, response) => {
    const enabledFlag = String(env.VIIM_SPONSORED_ENABLED ?? "true").trim().toLowerCase();
    const enabled = enabledFlag !== "false";

    let items = [];
    if (enabled) {
      items = resolveSponsoredItems(env.VIIM_SPONSORED_ITEMS_JSON, logger);

      if (typeof request.query.region === "string" && request.query.region.trim().length > 0) {
        const regionFilter = request.query.region.trim().toUpperCase();
        items = items.filter((item) => {
          const itemRegion = item.region.trim().toUpperCase();
          return itemRegion === regionFilter || itemRegion === "ALL";
        });
      }

      if (typeof request.query.placement === "string" && request.query.placement.trim().length > 0) {
        const placementFilter = request.query.placement.trim().toLowerCase();
        items = items.filter((item) => item.placement.trim().toLowerCase() === placementFilter);
      }
    }

    response.set("Cache-Control", "public, max-age=300");
    return response.status(200).json({
      sponsored: {
        enabled,
        placements: [...SPONSORED_PLACEMENTS],
        items
      }
    });
  });

  return router;
}
