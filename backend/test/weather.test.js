import assert from "node:assert/strict";
import { once } from "node:events";
import { test } from "node:test";
import express from "express";
import { createWeatherRouter } from "../src/routes/weather.js";
import {
  getPublicWeather,
  resetWeatherCacheForTests,
  roundCoordinate,
  WeatherProviderError
} from "../src/services/weatherProvider.js";

function sampleForecastPayload(overrides = {}) {
  return {
    current: {
      time: "2026-12-09T14:15",
      temperature_2m: 28.4,
      apparent_temperature: 29.1,
      precipitation: 1.2,
      rain: 1.2,
      snowfall: 0.0,
      weather_code: 61,
      wind_speed_10m: 14.5,
      wind_gusts_10m: 24.0,
      visibility: 9500,
      is_day: 1,
      ...overrides.current
    },
    hourly: {
      time: [
        "2026-12-09T13:00",
        "2026-12-09T14:00",
        "2026-12-09T15:00"
      ],
      precipitation_probability: [15, 65, 40],
      ...overrides.hourly
    }
  };
}

function jsonResponse(payload, status = 200) {
  return new Response(JSON.stringify(payload), {
    status,
    headers: { "Content-Type": "application/json" }
  });
}

test("roundCoordinate rounds to nearest 0.05 degrees with 2 decimals", () => {
  assert.deepEqual(roundCoordinate(12.3714), { numeric: 12.35, formatted: "12.35" });
  assert.deepEqual(roundCoordinate(-1.5197), { numeric: -1.5, formatted: "-1.50" });
  assert.deepEqual(roundCoordinate(43.6532), { numeric: 43.65, formatted: "43.65" });
  assert.deepEqual(roundCoordinate(-0.01), { numeric: 0, formatted: "0.00" });
});

test("GET /v1/weather/current rejects invalid or missing coordinates with 400", async () => {
  const app = express();
  app.use("/v1/weather", createWeatherRouter({
    getWeather: async () => {
      assert.fail("provider must not be called for invalid params");
    }
  }));
  const server = app.listen(0, "127.0.0.1");
  await once(server, "listening");
  const { port } = server.address();

  const invalidQueries = [
    "",
    "lat=12.37",
    "lon=-1.52",
    "lat=90.1&lon=0",
    "lat=-90.1&lon=0",
    "lat=12&lon=180.1",
    "lat=12&lon=-180.1",
    "lat=abc&lon=-1.52",
    "lat=&lon=-1.52",
    "lat=12.37&lon="
  ];

  try {
    for (const query of invalidQueries) {
      const response = await fetch(`http://127.0.0.1:${port}/v1/weather/current?${query}`);
      assert.equal(response.status, 400, `expected 400 for "${query}"`);
      assert.deepEqual(await response.json(), { error: "invalid_request" });
    }
  } finally {
    server.close();
  }
});

test("weatherProvider rounds coordinates to 0.05° and skips air-quality when lat >= 20", async () => {
  resetWeatherCacheForTests();
  const requestedUrls = [];

  const weather = await getPublicWeather({
    lat: 43.6532,
    lon: -79.3832,
    now: new Date("2026-12-09T14:15:00Z"),
    fetchImpl: async (url) => {
      requestedUrls.push(String(url));
      return jsonResponse(sampleForecastPayload({
        current: {
          temperature_2m: -3.5,
          apparent_temperature: -8.2,
          precipitation: 0.4,
          snowfall: 1.8,
          weather_code: 96,
          is_day: 0
        }
      }));
    }
  });

  assert.equal(requestedUrls.length, 1);
  assert.match(requestedUrls[0], /^https:\/\/api\.open-meteo\.com\/v1\/forecast\?latitude=43\.65&longitude=-79\.40&/);
  assert.deepEqual(weather, {
    observedAt: "2026-12-09T14:15",
    roundedLat: 43.65,
    roundedLon: -79.4,
    tempC: -3.5,
    feelsLikeC: -8.2,
    precipMmH: 0.4,
    precipProb1h: 65,
    snowCmH: 1.8,
    thunder: true,
    visibilityM: 9500,
    dustUgM3: null,
    windKmh: 14.5,
    gustKmh: 24.0,
    isDaylight: false,
    weatherCode: 96
  });
});

test("weatherProvider reuses 30-minute cache for nearby coordinates and coalesces concurrent misses", async () => {
  resetWeatherCacheForTests();
  let fetchCount = 0;

  const fetchImpl = async () => {
    fetchCount += 1;
    await new Promise((resolve) => setTimeout(resolve, 10));
    return jsonResponse(sampleForecastPayload());
  };

  const [first, second] = await Promise.all([
    getPublicWeather({
      lat: 43.651,
      lon: -79.381,
      now: new Date("2026-12-09T14:00:00Z"),
      fetchImpl
    }),
    getPublicWeather({
      lat: 43.674,
      lon: -79.399,
      now: new Date("2026-12-09T14:00:00Z"),
      fetchImpl
    })
  ]);

  assert.equal(fetchCount, 1);
  assert.deepEqual(second, first);

  const cached = await getPublicWeather({
    lat: 43.65,
    lon: -79.40,
    now: new Date("2026-12-09T14:29:59Z"),
    fetchImpl
  });
  assert.equal(fetchCount, 1);
  assert.deepEqual(cached, first);

  await getPublicWeather({
    lat: 43.65,
    lon: -79.40,
    now: new Date("2026-12-09T14:30:00Z"),
    fetchImpl
  });
  assert.equal(fetchCount, 2);
});

test("weatherProvider merges dust for lat < 20 and degrades gracefully if air quality fails", async () => {
  resetWeatherCacheForTests();
  const urls = [];

  const bfWeather = await getPublicWeather({
    lat: 12.3714,
    lon: -1.5197,
    now: new Date("2026-12-09T14:00:00Z"),
    fetchImpl: async (url) => {
      const target = String(url);
      urls.push(target);
      if (target.startsWith("https://air-quality-api.open-meteo.com/v1/air-quality")) {
        return jsonResponse({ current: { dust: 412.5 } });
      }
      return jsonResponse(sampleForecastPayload({
        current: { weather_code: 2, precipitation: 0, snowfall: 0 }
      }));
    }
  });

  assert.equal(urls.length, 2);
  assert.ok(urls.some((u) => u.includes("latitude=12.35&longitude=-1.50")));
  assert.equal(bfWeather.roundedLat, 12.35);
  assert.equal(bfWeather.roundedLon, -1.5);
  assert.equal(bfWeather.dustUgM3, 412.5);
  assert.equal(bfWeather.thunder, false);

  resetWeatherCacheForTests();
  const bfWithoutDust = await getPublicWeather({
    lat: 12.3714,
    lon: -1.5197,
    now: new Date("2026-12-09T14:00:00Z"),
    fetchImpl: async (url) => {
      if (String(url).startsWith("https://air-quality-api.open-meteo.com/")) {
        return new Response("upstream error", { status: 503 });
      }
      return jsonResponse(sampleForecastPayload());
    }
  });

  assert.equal(bfWithoutDust.dustUgM3, null);
  assert.equal(bfWithoutDust.tempC, 28.4);
});

test("weatherProvider returns 502 on upstream forecast errors and GET /v1/weather/current sets Cache-Control", async () => {
  resetWeatherCacheForTests();
  await assert.rejects(
    getPublicWeather({
      lat: 12.35,
      lon: -1.5,
      fetchImpl: async () => {
        throw new TypeError("network down");
      }
    }),
    (error) => error instanceof WeatherProviderError &&
      error.code === "weather_provider_unavailable" &&
      error.statusCode === 502
  );

  resetWeatherCacheForTests();
  await assert.rejects(
    getPublicWeather({
      lat: 12.35,
      lon: -1.5,
      fetchImpl: async () => jsonResponse({ current: {} })
    }),
    (error) => error instanceof WeatherProviderError &&
      error.code === "weather_provider_unavailable" &&
      error.statusCode === 502
  );

  const app = express();
  app.use("/v1/weather", createWeatherRouter({
    getWeather: async ({ lat, lon }) => {
      if (lat === 0) {
        throw new Error("unexpected internal failure");
      }
      return {
        observedAt: "2026-12-09T14:15",
        roundedLat: 12.35,
        roundedLon: -1.5,
        tempC: 30,
        feelsLikeC: 30,
        precipMmH: 0,
        precipProb1h: 0,
        snowCmH: 0,
        thunder: false,
        visibilityM: 10000,
        dustUgM3: 120,
        windKmh: 10,
        gustKmh: 15,
        isDaylight: true,
        weatherCode: 0
      };
    }
  }));
  const server = app.listen(0, "127.0.0.1");
  await once(server, "listening");
  const { port } = server.address();

  try {
    const ok = await fetch(`http://127.0.0.1:${port}/v1/weather/current?lat=12.37&lon=-1.52`);
    assert.equal(ok.status, 200);
    assert.equal(ok.headers.get("cache-control"), "public, max-age=1800, stale-if-error=3600");
    const body = await ok.json();
    assert.equal(body.dustUgM3, 120);

    const fail = await fetch(`http://127.0.0.1:${port}/v1/weather/current?lat=0&lon=0`);
    assert.equal(fail.status, 502);
    assert.deepEqual(await fail.json(), { error: "weather_provider_unavailable" });
  } finally {
    server.close();
  }
});
