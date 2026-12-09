package com.yamstack.viim.fuel

import com.yamstack.viim.diagnostics.ViimDiagnostics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.concurrent.TimeUnit
import kotlin.math.roundToLong

/** Erreurs de la recherche de prix (miroir de `BackendAPIError` pour ce flux). */
sealed class FuelPriceException(message: String) : Exception(message) {
    /** `apiStatus(404, "fuel_price_unavailable")` : aucune source qualifiée, aucun appel réseau. */
    class Unavailable : FuelPriceException("fuel_price_unavailable")
    class InvalidResponse : FuelPriceException("invalidResponse")
    class Network(cause: IOException) : FuelPriceException("network") { init { initCause(cause) } }
}

/** Miroir de `PublicFuelPriceQuote`. */
data class PublicFuelPriceQuote(
    val countryCode: String, val regionCode: String, val locality: String, val fuelType: VehicleFuelType, val pricePerLiter: Double,
    val currency: SupportedCurrency, val observedAtMs: Long, val retrievedAtMs: Long, val source: String, val sourceURL: String
) {
    fun isValid(requestedCountry: String, requestedRegion: String, requestedFuel: VehicleFuelType, nowMs: Long): Boolean {
        val country = requestedCountry.trim().uppercase(); val region = requestedRegion.trim().uppercase()
        val accepted = if (region == "ONTARIO") setOf("ON", "ONTARIO") else setOf(region)
        val maxAge = OfficialFuelPriceEvidenceContract.maximumAgeMs(source) ?: return false
        val sourceAge = nowMs - observedAtMs; val retrievalAge = nowMs - retrievedAtMs
        val loc = locality.trim()
        val countryAndCurrencyOk = if (source == OfficialFuelPriceEvidenceContract.BURKINA_ID) {
            countryCode.uppercase() == "BF" && country == "BF" &&
                currency == SupportedCurrency.XOF && pricePerLiter in 100.0..3000.0
        } else {
            countryCode.uppercase() == "CA" && country == "CA" && regionCode.uppercase() in accepted &&
                currency == SupportedCurrency.CAD && pricePerLiter in 0.20..5.00
        }
        return countryAndCurrencyOk &&
            requestedFuel == fuelType &&
            loc.isNotEmpty() && locality.length <= 80 && locality.none(Char::isISOControl) &&
            sourceAge >= -SKEW && sourceAge <= maxAge && retrievalAge >= -SKEW && retrievalAge <= 24 * 3600_000L &&
            observedAtMs <= retrievedAtMs + SKEW &&
            OfficialFuelPriceEvidenceContract.hasTrustedSource(source, sourceURL) &&
            OfficialFuelPriceEvidenceContract.supportsEvidence(source, fuelType, locality)
    }

    fun toSettings(evidence: FuelPriceLocationEvidence) = FuelSettings(currency.code, pricePerLiter, FuelPriceSource.OFFICIAL_PUBLIC_DATA.storage,
        observedAtMs, fuelType.storage, source, sourceURL, locality, evidence)

    companion object { const val SKEW = 5 * 60_000L }
}

/** Miroir de `OfficialFuelPriceLookupRoute`. */
enum class OfficialFuelPriceLookupRoute {
    ONTARIO_DIRECT, STATISTICS_CANADA_DIRECT, BURKINA_REGULATED, UNAVAILABLE;
    companion object {
        fun resolve(countryCode: String, regionCode: String): OfficialFuelPriceLookupRoute {
            val country = countryCode.trim().uppercase()
            if (country == "BF") return BURKINA_REGULATED
            if (country != "CA") return UNAVAILABLE
            return if (regionCode.trim().uppercase() in setOf("ON", "ONTARIO")) ONTARIO_DIRECT else STATISTICS_CANADA_DIRECT
        }
    }
}

fun interface OfficialFuelPriceFetching {
    suspend fun fetchCurrentPrice(countryCode: String, regionCode: String, locality: String, fuelType: VehicleFuelType, nowMs: Long): PublicFuelPriceQuote
}

/** Tarif officiel réglementé SONABHY au Burkina Faso (fonctionne également hors ligne). */
class BurkinaRegulatedFuelPriceClient : OfficialFuelPriceFetching {
    override suspend fun fetchCurrentPrice(
        countryCode: String,
        regionCode: String,
        locality: String,
        fuelType: VehicleFuelType,
        nowMs: Long
    ): PublicFuelPriceQuote {
        if (countryCode.trim().uppercase() != "BF") throw FuelPriceException.Unavailable()
        val price = when (fuelType) {
            VehicleFuelType.GASOLINE, VehicleFuelType.GASOLINE_HYBRID ->
                SUPER_XOF_PER_LITER
            VehicleFuelType.DIESEL, VehicleFuelType.DIESEL_HYBRID ->
                GASOIL_XOF_PER_LITER
            VehicleFuelType.ELECTRIC -> throw FuelPriceException.Unavailable()
        }
        val cleanLocality = evidenceLocality(locality)
        val cleanRegion = regionCode.trim().takeIf { it.isNotEmpty() && it.length <= 80 && it.none(Char::isISOControl) }
            ?: "BF"
        val quote = PublicFuelPriceQuote(
            countryCode = "BF",
            regionCode = cleanRegion,
            locality = cleanLocality,
            fuelType = fuelType,
            pricePerLiter = price,
            currency = SupportedCurrency.XOF,
            // Date d'effet réelle du tarif : il expire honnêtement après BURKINA_MAX_AGE_MS.
            observedAtMs = TARIFF_EFFECTIVE_AT_MS,
            retrievedAtMs = nowMs,
            source = OfficialFuelPriceEvidenceContract.BURKINA_ID,
            sourceURL = OfficialFuelPriceEvidenceContract.BURKINA_URL
        )
        if (!quote.isValid(countryCode, regionCode, fuelType, nowMs)) throw FuelPriceException.InvalidResponse()
        return quote
    }

    companion object {
        // Prix nationaux uniformes fixés par le gouvernement (SONABHY), en vigueur depuis le 10/08/2026 :
        // gasoil 675 -> 750 FCFA, Super 91 inchangé à 850 FCFA (Sidwaya, APA, Burkina24, août 2026).
        const val SUPER_XOF_PER_LITER = 850.0
        const val GASOIL_XOF_PER_LITER = 750.0
        const val TARIFF_EFFECTIVE_AT_MS = 1_786_320_000_000L // 10/08/2026 00:00 UTC

        fun evidenceLocality(locality: String): String {
            val norm = FuelText.alnum(locality)
            return when {
                "bobo" in norm -> "Bobo-Dioulasso"
                "ouaga" in norm -> "Ouagadougou"
                else -> locality.trim().takeIf { it.isNotEmpty() && it.length <= 80 && it.none(Char::isISOControl) }
                    ?: "Ouagadougou (réf. SONABHY)"
            }
        }
    }
}

/** Miroir de `OfficialFuelPriceLookupCoordinator` : une localité non couverte est refusée avant tout appel HTTP. */
class OfficialFuelPriceLookupCoordinator(
    private val ontario: OfficialFuelPriceFetching = OntarioPublicFuelPriceClient(),
    private val statcan: OfficialFuelPriceFetching = StatisticsCanadaPublicFuelPriceClient(),
    private val burkina: OfficialFuelPriceFetching = BurkinaRegulatedFuelPriceClient()
) {
    suspend fun fetchCurrentPrice(countryCode: String, regionCode: String, locality: String, fuelType: VehicleFuelType,
                                  nowMs: Long = System.currentTimeMillis()): PublicFuelPriceQuote =
        when (OfficialFuelPriceLookupRoute.resolve(countryCode, regionCode)) {
            OfficialFuelPriceLookupRoute.ONTARIO_DIRECT -> ontario.fetchCurrentPrice(countryCode, regionCode, locality, fuelType, nowMs)
            OfficialFuelPriceLookupRoute.STATISTICS_CANADA_DIRECT -> statcan.fetchCurrentPrice(countryCode, regionCode, locality, fuelType, nowMs)
            OfficialFuelPriceLookupRoute.BURKINA_REGULATED -> burkina.fetchCurrentPrice(countryCode, regionCode, locality, fuelType, nowMs)
            OfficialFuelPriceLookupRoute.UNAVAILABLE -> throw FuelPriceException.Unavailable()
        }
}

private fun validComponent(v: String) = v.trim().let { it.isNotEmpty() && it.length <= 80 && it.none(Char::isISOControl) }

private suspend fun boundedFetch(client: OkHttpClient, request: Request, maxBytes: Int, mime: String, trusted: (HttpUrl) -> Boolean): String =
    withContext(Dispatchers.IO) {
        try {
            client.newCall(request).execute().use { r ->
                val body = r.body ?: throw FuelPriceException.InvalidResponse()
                val src = body.source(); src.request(maxBytes + 1L)
                if (src.buffer.size > maxBytes || !r.isSuccessful) throw FuelPriceException.InvalidResponse()
                val type = body.contentType()?.let { "${it.type}/${it.subtype}".lowercase() }
                if (type != mime || !trusted(r.request.url)) throw FuelPriceException.InvalidResponse()
                src.buffer.readUtf8()
            }
        } catch (e: IOException) { throw FuelPriceException.Network(e) }
    }

/** Portage de `OntarioPublicFuelPriceClient` : relevé public lu sur l'appareil, sélection du marché locale. */
class OntarioPublicFuelPriceClient(private val client: OkHttpClient = OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS).build()) : OfficialFuelPriceFetching {
    override suspend fun fetchCurrentPrice(countryCode: String, regionCode: String, locality: String, fuelType: VehicleFuelType, nowMs: Long): PublicFuelPriceQuote {
        val provider = providerFuelType(fuelType)
        if (countryCode.trim().uppercase() != "CA" || regionCode.trim().uppercase() !in setOf("ON", "ONTARIO") || !validComponent(locality) || provider == null)
            throw FuelPriceException.Unavailable()
        val request = Request.Builder().url(OfficialFuelPriceEvidenceContract.ONTARIO_URL).get().header("Accept", "text/csv").build()
        val text = try { boundedFetch(client, request, 2_000_000, "text/csv", ::isTrustedResponseURL) }
        catch (e: FuelPriceException.Network) { ViimDiagnostics.log("api.fuelPrice.ontario.transport"); throw e }
        val (date, row) = latestRow(parseCSV(text), provider) ?: throw FuelPriceException.InvalidResponse()
        val (name, cents) = priceSelection(row, locality) ?: throw FuelPriceException.InvalidResponse()
        val quote = PublicFuelPriceQuote("CA", "ON", name, fuelType, Math.round(cents * 10).toDouble() / 1000, SupportedCurrency.CAD,
            date, nowMs, OfficialFuelPriceEvidenceContract.ONTARIO_ID, OfficialFuelPriceEvidenceContract.ONTARIO_URL)
        if (!quote.isValid(countryCode, regionCode, fuelType, nowMs)) throw FuelPriceException.InvalidResponse()
        ViimDiagnostics.log("api.fuelPrice.ontario.success observedAt=${date / 1000}")
        return quote
    }

    private class Market(val displayName: String, val aliases: List<String>, val columns: List<String>)

    companion object {
        private const val REDIRECT_HOST = "prod-energy-fuel-prices.s3.amazonaws.com"
        private val markets = listOf(
            Market("Ottawa", listOf("ottawa"), listOf("Ottawa")),
            Market("Toronto", listOf("toronto"), listOf("Toronto West/Ouest", "Toronto East/Est")),
            Market("Windsor", listOf("windsor"), listOf("Windsor")),
            Market("London", listOf("london"), listOf("London")),
            Market("Peterborough", listOf("peterborough"), listOf("Peterborough")),
            Market("St. Catharines", listOf("stcatharines", "saintcatharines"), listOf("St. Catharine's")),
            Market("Sudbury", listOf("sudbury", "greatersudbury"), listOf("Sudbury")),
            Market("Sault Ste. Marie", listOf("saultstemarie", "saultsaintemarie"), listOf("Sault Saint Marie")),
            Market("Thunder Bay", listOf("thunderbay"), listOf("Thunder Bay")),
            Market("North Bay", listOf("northbay"), listOf("North Bay")),
            Market("Timmins", listOf("timmins"), listOf("Timmins")),
            Market("Kenora", listOf("kenora"), listOf("Kenora")),
            Market("Parry Sound", listOf("parrysound"), listOf("Parry Sound"))
        )

        fun isTrustedResponseURL(url: HttpUrl): Boolean {
            if (!url.isHttps || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty() || url.query != null || url.fragment != null) return false
            if (url.host in setOf("ontario.ca", "www.ontario.ca")) return url.encodedPath == "/v1/files/fuel-prices/fueltypesall.csv"
            return url.host == REDIRECT_HOST && url.encodedPath == "/fueltypesall.csv"
        }

        fun providerFuelType(t: VehicleFuelType) = when (t) {
            VehicleFuelType.GASOLINE, VehicleFuelType.GASOLINE_HYBRID -> "Regular Unleaded Gasoline"
            VehicleFuelType.DIESEL, VehicleFuelType.DIESEL_HYBRID -> "Diesel"
            VehicleFuelType.ELECTRIC -> null
        }

        /** Nom canonique du marché, partagé par la preuve et le cache. */
        fun evidenceLocality(locality: String) = market(locality)?.displayName ?: "Ontario"

        private fun market(locality: String): Market? { val n = FuelText.alnum(locality); return markets.firstOrNull { m -> m.aliases.any { it in n } } }

        internal fun latestRow(rows: List<Map<String, String>>, provider: String): Pair<Long, Map<String, String>>? {
            val f = DateTimeFormatter.ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.STRICT)
            return rows.mapNotNull { v ->
                if (v["Fuel Type"] != provider) return@mapNotNull null
                val d = v["Date"]?.let { runCatching { LocalDate.parse(it, f) }.getOrNull() } ?: return@mapNotNull null
                d.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() to v
            }.maxByOrNull { it.first }
        }

        internal fun priceSelection(row: Map<String, String>, locality: String): Pair<String, Double>? {
            val m = market(locality)
            val values = (m?.columns ?: listOf("Ontario Average/Moyenne provinciale")).mapNotNull { row[it]?.toDoubleOrNull()?.takeIf { v -> v.isFinite() && v > 0 } }
            if (values.isEmpty()) return null
            return (m?.displayName ?: "Ontario") to values.average()
        }

        internal fun parseCSV(text: String): List<Map<String, String>> {
            val records = mutableListOf<List<String>>(); var record = mutableListOf<String>(); val field = StringBuilder(); var quoted = false
            var i = 0
            while (i < text.length) {
                val ch = text[i]
                when {
                    ch == '"' -> if (quoted && i + 1 < text.length) { if (text[i + 1] == '"') { field.append('"'); i++ } else quoted = false } else quoted = !quoted
                    ch == ',' && !quoted -> { record.add(field.toString().trim()); field.clear() }
                    (ch == '\n' || ch == '\r') && !quoted -> {
                        if (ch == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                        record.add(field.toString().trim()); if (record.any { it.isNotEmpty() }) records.add(record)
                        record = mutableListOf(); field.clear()
                    }
                    else -> field.append(ch)
                }
                i++
            }
            if (field.isNotEmpty() || record.isNotEmpty()) { record.add(field.toString().trim()); records.add(record) }
            val headers = records.firstOrNull()
            if (quoted || headers == null || "Date" !in headers || "Fuel Type" !in headers) throw FuelPriceException.InvalidResponse()
            return records.drop(1).map { fields -> headers.withIndex().filter { it.value.isNotEmpty() }.associate { (i, h) -> h to (fields.getOrNull(i) ?: "") } }
        }
    }
}

/** Portage de `StatisticsCanadaPublicFuelPriceClient` : la ville devient localement un identifiant de série. */
class StatisticsCanadaPublicFuelPriceClient(private val client: OkHttpClient = OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS).build()) : OfficialFuelPriceFetching {
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun fetchCurrentPrice(countryCode: String, regionCode: String, locality: String, fuelType: VehicleFuelType, nowMs: Long): PublicFuelPriceQuote {
        val region = regionCode.trim(); val loc = locality.trim(); val fuelMember = fuelMemberID(fuelType)
        if (countryCode.trim().uppercase() != "CA" || !validComponent(region) || !validComponent(loc) || fuelMember == null) throw FuelPriceException.Unavailable()
        val market = market(region, loc)
        // Aucune moyenne nationale diesel n'est publiée : refuser avant le réseau.
        if (market.first == 20 && fuelMember == 6) throw FuelPriceException.Unavailable()
        val coordinate = "${market.first}.$fuelMember.0.0.0.0.0.0.0.0"
        val body = """[{"productId":$PRODUCT_ID,"coordinate":"$coordinate","latestN":3}]""".toRequestBody("application/json".toMediaType())
        val request = Request.Builder().url(ENDPOINT).post(body).header("Accept", "application/json").build()
        val text = try { boundedFetch(client, request, 128_000, "application/json") { it.toString() == ENDPOINT } }
        catch (e: FuelPriceException.Network) { ViimDiagnostics.log("api.fuelPrice.statcan.transport"); throw e }
        val point = parseResponse(text, coordinate, nowMs) ?: throw FuelPriceException.InvalidResponse()
        val quote = PublicFuelPriceQuote("CA", region.uppercase(), market.second, fuelType, Math.round(point.value * 10).toDouble() / 1000, SupportedCurrency.CAD,
            point.periodEndMs, nowMs, OfficialFuelPriceEvidenceContract.STATCAN_ID, OfficialFuelPriceEvidenceContract.STATCAN_URL)
        if (!quote.isValid(countryCode, regionCode, fuelType, nowMs)) throw FuelPriceException.InvalidResponse()
        ViimDiagnostics.log("api.fuelPrice.statcan.success releasedAt=${point.releasedMs / 1000}")
        return quote
    }

    internal data class ValidPoint(val referenceMs: Long, val periodEndMs: Long, val releasedMs: Long, val value: Double)

    internal fun parseResponse(text: String, coordinate: String, nowMs: Long): ValidPoint? = runCatching {
        val arr = json.parseToJsonElement(text).jsonArray
        if (arr.size != 1) return null
        val r = arr[0].jsonObject
        if (r["status"]?.jsonPrimitive?.content != "SUCCESS") return null
        val o = r["object"]?.jsonObject ?: return null
        if (o["responseStatusCode"]?.jsonPrimitive?.int != 0 || o["productId"]?.jsonPrimitive?.int != PRODUCT_ID ||
            o["coordinate"]?.jsonPrimitive?.content != coordinate || (o["vectorId"]?.jsonPrimitive?.long ?: 0) <= 0) return null
        val points = o["vectorDataPoint"]?.jsonArray ?: return null
        if (points.size !in 1..3) return null
        points.mapNotNull { validPoint(it.jsonObject, nowMs) }.maxByOrNull { it.referenceMs }
    }.getOrNull()

    private fun validPoint(p: JsonObject, nowMs: Long): ValidPoint? {
        fun i(k: String) = p[k]?.jsonPrimitive?.intOrNull
        val value = p["value"]?.jsonPrimitive?.doubleOrNull ?: return null
        if (!value.isFinite() || value !in 20.0..500.0 || i("decimals") != 1 || i("scalarFactorCode") != 0 || i("symbolCode") != 0 ||
            i("statusCode") != 0 || i("securityLevelCode") != 0 || i("frequencyCode") != 6) return null
        val ref = p["refPer"]?.jsonPrimitive?.content?.let { runCatching { LocalDate.parse(it, DateTimeFormatter.ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.STRICT)) }.getOrNull() } ?: return null
        val released = p["releaseTime"]?.jsonPrimitive?.content?.let {
            runCatching { LocalDateTime.parse(it, DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm").withResolverStyle(ResolverStyle.STRICT)).atZone(ZoneId.of("America/Toronto")).toInstant().toEpochMilli() }.getOrNull()
        } ?: return null
        val refMs = ref.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val refAge = nowMs - refMs; val releaseAge = nowMs - released
        if (refAge < -SKEW || refAge > 95L * 86_400_000 || releaseAge < -SKEW || releaseAge > 45L * 86_400_000 || released < refMs) return null
        val periodEnd = ref.plusMonths(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() - 1000
        return ValidPoint(refMs, periodEnd, released, value)
    }

    companion object {
        private const val PRODUCT_ID = 18_100_001
        private const val ENDPOINT = "https://www150.statcan.gc.ca/t1/wds/rest/getDataFromCubePidCoordAndLatestNPeriods"
        private const val SKEW = 5 * 60_000L

        private fun fuelMemberID(t: VehicleFuelType) = when (t) {
            VehicleFuelType.GASOLINE, VehicleFuelType.GASOLINE_HYBRID -> 2
            VehicleFuelType.DIESEL, VehicleFuelType.DIESEL_HYBRID -> 6
            VehicleFuelType.ELECTRIC -> null
        }

        private class Market(val id: Int, val name: String, val regions: Set<String>, val localities: List<String>)
        private val markets = listOf(
            Market(2, "St. John's", setOf("nl", "newfoundlandandlabrador", "terreneuveetlabrador"), listOf("stjohns", "saintjohns")),
            Market(3, "Charlottetown et Summerside", setOf("pe", "pei", "princeedwardisland", "ileduprinceedouard"), listOf("charlottetown", "summerside")),
            Market(4, "Halifax", setOf("ns", "novascotia", "nouvelleecosse"), listOf("halifax")),
            Market(5, "Saint John", setOf("nb", "newbrunswick", "nouveaubrunswick"), listOf("saintjohn", "stjohn")),
            Market(6, "Québec", setOf("qc", "quebec"), listOf("quebec", "quebeccity")),
            Market(7, "Montréal", setOf("qc", "quebec"), listOf("montreal")),
            Market(11, "Winnipeg", setOf("mb", "manitoba"), listOf("winnipeg")),
            Market(12, "Regina", setOf("sk", "saskatchewan"), listOf("regina")),
            Market(13, "Saskatoon", setOf("sk", "saskatchewan"), listOf("saskatoon")),
            Market(14, "Edmonton", setOf("ab", "alberta"), listOf("edmonton")),
            Market(15, "Calgary", setOf("ab", "alberta"), listOf("calgary")),
            Market(16, "Vancouver", setOf("bc", "britishcolumbia", "colombiebritannique"), listOf("vancouver")),
            Market(17, "Victoria", setOf("bc", "britishcolumbia", "colombiebritannique"), listOf("victoria")),
            Market(18, "Whitehorse", setOf("yt", "yukon"), listOf("whitehorse")),
            Market(19, "Yellowknife", setOf("nt", "nwt", "northwestterritories", "territoiresdunordouest"), listOf("yellowknife"))
        )

        internal fun market(region: String, locality: String): Pair<Int, String> {
            val r = FuelText.alnum(region); val l = FuelText.alnum(locality)
            val m = markets.firstOrNull { r in it.regions && it.localities.any { a -> a in l } } ?: return 20 to "Canada"
            return m.id to m.name
        }

        fun evidenceLocality(region: String, locality: String) = market(region, locality).second
    }
}
