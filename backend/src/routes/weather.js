import { Router } from "express";
import { getPublicWeather, WeatherProviderError } from "../services/weatherProvider.js";

function parseCoordinateParam(rawValue, min, max) {
  if (typeof rawValue !== "string") {
    return null;
  }
  const trimmed = rawValue.trim();
  if (!trimmed) {
    return null;
  }
  const numeric = Number(trimmed);
  if (!Number.isFinite(numeric) || numeric < min || numeric > max) {
    return null;
  }
  return numeric;
}

/**
 * Router mounted at /v1/weather for coarse-rounded live weather snapshots.
 */
export function createWeatherRouter({ getWeather = getPublicWeather } = {}) {
  const router = Router();

  router.get("/current", async (request, response) => {
    const lat = parseCoordinateParam(request.query.lat, -90, 90);
    const lon = parseCoordinateParam(request.query.lon, -180, 180);

    if (lat === null || lon === null) {
      return response.status(400).json({ error: "invalid_request" });
    }

    try {
      const weather = await getWeather({ lat, lon });
      response.set("Cache-Control", "public, max-age=1800, stale-if-error=3600");
      return response.status(200).json(weather);
    } catch (error) {
      if (error instanceof WeatherProviderError) {
        return response.status(error.statusCode).json({ error: error.code });
      }
      return response.status(502).json({ error: "weather_provider_unavailable" });
    }
  });

  return router;
}
