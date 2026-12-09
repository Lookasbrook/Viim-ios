import CoreLocation
import Foundation

struct WeatherSnapshot: Codable, Equatable {
    let observedAt: Date
    let tempC: Double
    let feelsLikeC: Double
    let precipMmH: Double
    let precipProb1h: Int
    let snowCmH: Double
    let thunder: Bool
    let visibilityM: Double?
    let dustUgM3: Double?
    let windKmh: Double
    let gustKmh: Double
    let isDaylight: Bool
    let weatherCode: Int
}

protocol WeatherFetching: AnyObject {
    func fetchCurrentWeather(
        latitude: Double,
        longitude: Double,
        now: Date
    ) async throws -> WeatherSnapshot
}

/// Client météo orienté vie privée : les coordonnées sont toujours arrondies
/// à 0,05° (~5 km) avant tout appel réseau et mises en cache 30 minutes.
final class OpenMeteoWeatherClient: WeatherFetching {
    static let shared = OpenMeteoWeatherClient()

    private static let cacheTTL: TimeInterval = 30 * 60
    private static let requestTimeout: TimeInterval = 8
    private static let backendWeatherURL = URL(string: "https://api.burktech-ia.com/v1/weather/current")!

    private let session: URLSession
    private let cacheLock = NSLock()
    private var cache: [String: (fetchedAt: Date, snapshot: WeatherSnapshot)] = [:]

    init(session: URLSession = .shared) {
        self.session = session
    }

    static func roundCoordinate(_ value: Double) -> Double {
        (value * 20.0).rounded() / 20.0
    }

    func fetchCurrentWeather(
        latitude: Double,
        longitude: Double,
        now: Date = Date()
    ) async throws -> WeatherSnapshot {
        let rLat = Self.roundCoordinate(latitude)
        let rLon = Self.roundCoordinate(longitude)
        let cacheKey = String(format: "%.2f,%.2f", rLat, rLon)

        cacheLock.lock()
        if let entry = cache[cacheKey],
           now.timeIntervalSince(entry.fetchedAt) >= 0,
           now.timeIntervalSince(entry.fetchedAt) < Self.cacheTTL {
            let cached = entry.snapshot
            cacheLock.unlock()
            return cached
        }
        cacheLock.unlock()

        let snapshot: WeatherSnapshot
        if let backendSnapshot = try? await fetchFromBackend(lat: rLat, lon: rLon, now: now) {
            snapshot = backendSnapshot
        } else {
            snapshot = try await fetchDirectlyFromOpenMeteo(lat: rLat, lon: rLon, now: now)
        }

        cacheLock.lock()
        cache[cacheKey] = (fetchedAt: now, snapshot: snapshot)
        cacheLock.unlock()
        return snapshot
    }

    private func fetchFromBackend(lat: Double, lon: Double, now: Date) async throws -> WeatherSnapshot {
        guard var components = URLComponents(url: Self.backendWeatherURL, resolvingAgainstBaseURL: false) else {
            throw BackendAPIError.invalidURL
        }
        components.queryItems = [
            URLQueryItem(name: "lat", value: String(format: "%.2f", lat)),
            URLQueryItem(name: "lon", value: String(format: "%.2f", lon))
        ]
        guard let url = components.url else {
            throw BackendAPIError.invalidURL
        }
        var request = URLRequest(url: url, timeoutInterval: 4)
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        let (data, response) = try await session.data(for: request, delegate: RedirectRefusingDelegate.shared)
        guard let http = response as? HTTPURLResponse, 200..<300 ~= http.statusCode else {
            throw BackendAPIError.invalidResponse
        }
        let payload = try JSONDecoder().decode(BackendWeatherPayload.self, from: data)
        let observed = ISO8601DateFormatter().date(from: payload.observedAt) ?? now
        return WeatherSnapshot(
            observedAt: observed,
            tempC: payload.tempC,
            feelsLikeC: payload.feelsLikeC,
            precipMmH: payload.precipMmH,
            precipProb1h: payload.precipProb1h,
            snowCmH: payload.snowCmH,
            thunder: payload.thunder,
            visibilityM: payload.visibilityM,
            dustUgM3: payload.dustUgM3,
            windKmh: payload.windKmh,
            gustKmh: payload.gustKmh,
            isDaylight: payload.isDaylight,
            weatherCode: payload.weatherCode
        )
    }

    private func fetchDirectlyFromOpenMeteo(lat: Double, lon: Double, now: Date) async throws -> WeatherSnapshot {
        var components = URLComponents(string: "https://api.open-meteo.com/v1/forecast")!
        components.queryItems = [
            URLQueryItem(name: "latitude", value: String(format: "%.2f", lat)),
            URLQueryItem(name: "longitude", value: String(format: "%.2f", lon)),
            URLQueryItem(
                name: "current",
                value: "temperature_2m,apparent_temperature,precipitation,rain,snowfall,weather_code,wind_speed_10m,wind_gusts_10m,visibility,is_day"
            ),
            URLQueryItem(name: "hourly", value: "precipitation_probability"),
            URLQueryItem(name: "forecast_days", value: "1"),
            URLQueryItem(name: "timezone", value: "auto")
        ]
        guard let forecastURL = components.url else {
            throw BackendAPIError.invalidURL
        }

        var request = URLRequest(url: forecastURL, timeoutInterval: Self.requestTimeout)
        request.setValue("application/json", forHTTPHeaderField: "Accept")

        async let forecastDataTask = session.data(for: request, delegate: RedirectRefusingDelegate.shared)
        let shouldQueryDust = lat < 20.0
        async let dustValueTask: Double? = shouldQueryDust ? fetchDustUgM3(lat: lat, lon: lon) : nil

        let (data, response) = try await forecastDataTask
        guard let http = response as? HTTPURLResponse, 200..<300 ~= http.statusCode else {
            throw BackendAPIError.invalidResponse
        }
        let decoded = try JSONDecoder().decode(OpenMeteoForecastResponse.self, from: data)
        let current = decoded.current
        let prob = Self.currentHourPrecipitationProbability(
            currentTime: current.time,
            hourly: decoded.hourly
        ) ?? 0
        let code = current.weatherCode ?? 0
        let dust = await dustValueTask

        return WeatherSnapshot(
            observedAt: now,
            tempC: current.temperature2m ?? 25.0,
            feelsLikeC: current.apparentTemperature ?? current.temperature2m ?? 25.0,
            precipMmH: max(current.precipitation ?? 0.0, current.rain ?? 0.0),
            precipProb1h: max(0, min(100, prob)),
            snowCmH: current.snowfall ?? 0.0,
            thunder: code >= 95,
            visibilityM: current.visibility,
            dustUgM3: dust,
            windKmh: current.windSpeed10m ?? 0.0,
            gustKmh: current.windGusts10m ?? current.windSpeed10m ?? 0.0,
            isDaylight: (current.isDay ?? 1) != 0,
            weatherCode: code
        )
    }

    static func currentHourPrecipitationProbability(
        currentTime: String?,
        hourlyTimes: [String]?,
        probabilities: [Int?]?
    ) -> Int? {
        guard let probabilities, !probabilities.isEmpty else { return nil }
        if let currentTime, let hourlyTimes, currentTime.count >= 13 {
            let currentHourPrefix = String(currentTime.prefix(13))
            if let index = hourlyTimes.firstIndex(where: { $0.hasPrefix(currentHourPrefix) }),
               index < probabilities.count {
                return probabilities[index]
            }
        }
        return nil
    }

    private static func currentHourPrecipitationProbability(
        currentTime: String?,
        hourly: OpenMeteoForecastResponse.HourlyBlock?
    ) -> Int? {
        currentHourPrecipitationProbability(
            currentTime: currentTime,
            hourlyTimes: hourly?.time,
            probabilities: hourly?.precipitationProbability
        )
    }

    private func fetchDustUgM3(lat: Double, lon: Double) async -> Double? {
        var components = URLComponents(string: "https://air-quality-api.open-meteo.com/v1/air-quality")
        components?.queryItems = [
            URLQueryItem(name: "latitude", value: String(format: "%.2f", lat)),
            URLQueryItem(name: "longitude", value: String(format: "%.2f", lon)),
            URLQueryItem(name: "current", value: "dust")
        ]
        guard let url = components?.url else { return nil }
        var request = URLRequest(url: url, timeoutInterval: 5)
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        guard let (data, response) = try? await session.data(for: request, delegate: RedirectRefusingDelegate.shared),
              let http = response as? HTTPURLResponse,
              200..<300 ~= http.statusCode,
              let decoded = try? JSONDecoder().decode(OpenMeteoAirQualityResponse.self, from: data) else {
            return nil
        }
        return decoded.current?.dust
    }

    private struct BackendWeatherPayload: Decodable {
        let observedAt: String
        let tempC: Double
        let feelsLikeC: Double
        let precipMmH: Double
        let precipProb1h: Int
        let snowCmH: Double
        let thunder: Bool
        let visibilityM: Double?
        let dustUgM3: Double?
        let windKmh: Double
        let gustKmh: Double
        let isDaylight: Bool
        let weatherCode: Int
    }

    private struct OpenMeteoForecastResponse: Decodable {
        let current: CurrentBlock
        let hourly: HourlyBlock?

        struct CurrentBlock: Decodable {
            let time: String?
            let temperature2m: Double?
            let apparentTemperature: Double?
            let precipitation: Double?
            let rain: Double?
            let snowfall: Double?
            let weatherCode: Int?
            let windSpeed10m: Double?
            let windGusts10m: Double?
            let visibility: Double?
            let isDay: Int?

            private enum CodingKeys: String, CodingKey {
                case time
                case temperature2m = "temperature_2m"
                case apparentTemperature = "apparent_temperature"
                case precipitation
                case rain
                case snowfall
                case weatherCode = "weather_code"
                case windSpeed10m = "wind_speed_10m"
                case windGusts10m = "wind_gusts_10m"
                case visibility
                case isDay = "is_day"
            }
        }

        struct HourlyBlock: Decodable {
            let time: [String]?
            let precipitationProbability: [Int?]?

            private enum CodingKeys: String, CodingKey {
                case time
                case precipitationProbability = "precipitation_probability"
            }
        }
    }

    private struct OpenMeteoAirQualityResponse: Decodable {
        let current: DustBlock?

        struct DustBlock: Decodable {
            let dust: Double?
        }
    }
}
