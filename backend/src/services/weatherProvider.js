const FORECAST_BASE_URL = "https://api.open-meteo.com/v1/forecast";
const AIR_QUALITY_BASE_URL = "https://air-quality-api.open-meteo.com/v1/air-quality";
const CACHE_TTL_MS = 30 * 60 * 1_000;
const REQUEST_TIMEOUT_MS = 8_000;
const MAX_CACHE_ENTRIES = 500;

const weatherCache = new Map();
const pendingWeatherLoads = new Map();

export class WeatherProviderError extends Error {
  constructor(code, statusCode) {
    super(code);
    this.code = code;
    this.statusCode = statusCode;
  }
}

/**
 * Rounds a coordinate to the nearest 0.05 degrees for privacy and cache reuse.
 */
export function roundCoordinate(value) {
  const rounded = Math.round(value * 20) / 20;
  const numeric = rounded === 0 ? 0 : Number(rounded.toFixed(2));
  return {
    numeric,
    formatted: numeric.toFixed(2)
  };
}

function finiteNumberOr(value, fallback) {
  return typeof value === "number" && Number.isFinite(value) ? value : fallback;
}

function finiteNumberOrNull(value) {
  return typeof value === "number" && Number.isFinite(value) ? value : null;
}

function extractPrecipProb1h(hourly, currentTime, nowMs) {
  if (!hourly || !Array.isArray(hourly.time) || !Array.isArray(hourly.precipitation_probability)) {
    return 0;
  }

  const len = Math.min(hourly.time.length, hourly.precipitation_probability.length);
  if (len === 0) {
    return 0;
  }

  if (typeof currentTime === "string" && currentTime.length >= 13) {
    const hourPrefix = currentTime.slice(0, 13);
    for (let index = 0; index < len; index += 1) {
      const slot = hourly.time[index];
      if (typeof slot === "string" && slot.slice(0, 13) === hourPrefix) {
        return finiteNumberOr(hourly.precipitation_probability[index], 0);
      }
    }
  }

  const parsedCurrent = typeof currentTime === "string" ? Date.parse(currentTime) : Number.NaN;
  const targetMs = Number.isFinite(parsedCurrent) ? parsedCurrent : nowMs;
  let bestIndex = -1;
  let bestDiff = Number.POSITIVE_INFINITY;

  for (let index = 0; index < len; index += 1) {
    const slotMs = typeof hourly.time[index] === "string" ? Date.parse(hourly.time[index]) : Number.NaN;
    if (!Number.isFinite(slotMs)) {
      continue;
    }
    const diff = Math.abs(slotMs - targetMs);
    if (diff < bestDiff) {
      bestDiff = diff;
      bestIndex = index;
    }
  }

  if (bestIndex >= 0) {
    return finiteNumberOr(hourly.precipitation_probability[bestIndex], 0);
  }

  return finiteNumberOr(hourly.precipitation_probability[0], 0);
}

async function fetchJson(url, fetchImpl) {
  const response = await fetchImpl(url, {
    headers: { Accept: "application/json" },
    // Les coordonnées sont dans l'URL : aucune redirection vers un autre hôte.
    redirect: "error",
    signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS)
  });

  if (!response.ok) {
    throw new WeatherProviderError("weather_provider_unavailable", 502);
  }

  return response.json();
}

function buildForecastUrl(rLat, rLon) {
  return `${FORECAST_BASE_URL}?latitude=${rLat}&longitude=${rLon}&current=temperature_2m,apparent_temperature,precipitation,rain,snowfall,weather_code,wind_speed_10m,wind_gusts_10m,visibility,is_day&hourly=precipitation_probability&forecast_days=1&timezone=auto`;
}

function buildAirQualityUrl(rLat, rLon) {
  return `${AIR_QUALITY_BASE_URL}?latitude=${rLat}&longitude=${rLon}&current=dust`;
}

function storeInCache(cacheKey, value, nowMs) {
  if (weatherCache.size >= MAX_CACHE_ENTRIES) {
    const oldestKey = weatherCache.keys().next().value;
    if (oldestKey !== undefined) {
      weatherCache.delete(oldestKey);
    }
  }
  weatherCache.set(cacheKey, { loadedAt: nowMs, value });
}

async function fetchWeatherSnapshot({
  rLat,
  rLon,
  cacheKey,
  fetchImpl,
  now
}) {
  const forecastPromise = fetchJson(buildForecastUrl(rLat.formatted, rLon.formatted), fetchImpl);
  const airQualityPromise = rLat.numeric < 20
    ? fetchJson(buildAirQualityUrl(rLat.formatted, rLon.formatted), fetchImpl)
    : Promise.resolve(null);

  const [forecastResult, airQualityResult] = await Promise.allSettled([
    forecastPromise,
    airQualityPromise
  ]);

  if (forecastResult.status !== "fulfilled") {
    throw new WeatherProviderError("weather_provider_unavailable", 502);
  }

  const forecast = forecastResult.value;
  const current = forecast?.current;
  if (!current || typeof current !== "object" ||
      typeof current.temperature_2m !== "number" || !Number.isFinite(current.temperature_2m)) {
    throw new WeatherProviderError("weather_provider_unavailable", 502);
  }

  const dustUgM3 = airQualityResult.status === "fulfilled"
    ? finiteNumberOrNull(airQualityResult.value?.current?.dust)
    : null;

  const weatherCode = finiteNumberOr(current.weather_code, 0);
  const windKmh = finiteNumberOr(current.wind_speed_10m, 0);
  const precipMmH = finiteNumberOr(current.precipitation, finiteNumberOr(current.rain, 0));

  const snapshot = {
    observedAt: typeof current.time === "string" && current.time.trim()
      ? current.time.trim()
      : now.toISOString(),
    roundedLat: rLat.numeric,
    roundedLon: rLon.numeric,
    tempC: current.temperature_2m,
    feelsLikeC: finiteNumberOr(current.apparent_temperature, current.temperature_2m),
    precipMmH,
    precipProb1h: extractPrecipProb1h(forecast?.hourly, current.time, now.getTime()),
    snowCmH: finiteNumberOr(current.snowfall, 0),
    thunder: weatherCode >= 95,
    visibilityM: finiteNumberOrNull(current.visibility),
    dustUgM3,
    windKmh,
    gustKmh: finiteNumberOr(current.wind_gusts_10m, windKmh),
    isDaylight: current.is_day === 1 || current.is_day === true,
    weatherCode
  };

  storeInCache(cacheKey, snapshot, now.getTime());
  return snapshot;
}

/**
 * Fetches normalized weather data for coordinates rounded to 0.05 degrees,
 * caching responses in memory for 30 minutes and coalescing concurrent misses.
 */
export async function getPublicWeather({
  lat,
  lon,
  fetchImpl = fetch,
  now = new Date()
}) {
  if (typeof lat !== "number" || !Number.isFinite(lat) || lat < -90 || lat > 90 ||
      typeof lon !== "number" || !Number.isFinite(lon) || lon < -180 || lon > 180) {
    throw new WeatherProviderError("invalid_request", 400);
  }

  const rLat = roundCoordinate(lat);
  const rLon = roundCoordinate(lon);
  const cacheKey = `${rLat.formatted},${rLon.formatted}`;
  const nowMs = now.getTime();

  const cached = weatherCache.get(cacheKey);
  if (cached && nowMs - cached.loadedAt < CACHE_TTL_MS) {
    return cached.value;
  }

  const pending = pendingWeatherLoads.get(cacheKey);
  if (pending) {
    return pending;
  }

  const loadPromise = fetchWeatherSnapshot({
    rLat,
    rLon,
    cacheKey,
    fetchImpl,
    now
  });
  pendingWeatherLoads.set(cacheKey, loadPromise);

  try {
    return await loadPromise;
  } finally {
    pendingWeatherLoads.delete(cacheKey);
  }
}

export function resetWeatherCacheForTests() {
  weatherCache.clear();
  pendingWeatherLoads.clear();
}
