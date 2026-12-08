package com.yamstack.viim.fuel

import com.yamstack.viim.core.VehicleType
import com.yamstack.viim.profile.UserProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.security.MessageDigest
import java.text.NumberFormat
import java.time.Year
import java.util.concurrent.TimeUnit

/** Miroir de `PublicVehicleCatalogError`. */
sealed class PublicVehicleCatalogException(message: String) : Exception(message) {
    class InvalidRequest : PublicVehicleCatalogException("invalidRequest")
    class InvalidResponse : PublicVehicleCatalogException("invalidResponse")
    class ApiStatus(val status: Int) : PublicVehicleCatalogException("apiStatus $status")
    class Network(cause: IOException) : PublicVehicleCatalogException("network") { init { initCause(cause) } }
    class ResponseTooLarge : PublicVehicleCatalogException("responseTooLarge")
    class UntrustedResponse : PublicVehicleCatalogException("untrustedResponse")
    class IdentityMismatch : PublicVehicleCatalogException("identityMismatch")
}

/** Miroir de `FuelEconomyVehicleVariant`. */
@Serializable
data class FuelEconomyVehicleVariant(val recordID: String, val description: String, val sourceIdentifier: String = FuelEconomyVehicleClient.SOURCE_ID) {
    val id get() = "$sourceIdentifier#$recordID"
    val isValid: Boolean get() {
        if (description.isBlank()) return false
        return when (sourceIdentifier) {
            FuelEconomyVehicleClient.SOURCE_ID -> recordID.isNotEmpty() && recordID.length <= 12 && recordID.all(Char::isDigit)
            NRCanVehicleClient.SOURCE_ID -> NRCanVehicleClient.isValidRecordID(recordID)
            else -> false
        }
    }
}

/**
 * Miroir de `VerifiedVehicleSpecification` : une fiche n'est « vérifiée » que si identité, valeurs et
 * provenance officielle passent tous les contrôles, y compris après décodage.
 */
@Serializable
data class VerifiedVehicleSpecification(
    val version: Int = SCHEMA_VERSION,
    val sourceIdentifier: String,
    val sourceRecordID: String,
    val sourceURL: String,
    val retrievedAtMs: Long,
    val year: Int,
    val make: String,
    val model: String,
    val variant: String,
    val engineDescription: String,
    val transmission: String,
    val fuelType: String,
    val cityLitersPer100Km: Double,
    val highwayLitersPer100Km: Double,
    val combinedLitersPer100Km: Double
) {
    val vehicleFuelType get() = VehicleFuelType.fromStorage(fuelType)

    val hasTrustedEvidence: Boolean get() {
        val type = vehicleFuelType ?: return false
        if (version != SCHEMA_VERSION || year !in 1984..(Year.now().value + 1) ||
            !meaningful(make, 80) || !meaningful(model, 120) || !meaningful(variant, 240) ||
            !meaningful(engineDescription, 160) || !meaningful(transmission, 120) || !type.supportsLiquidFuelEstimate ||
            !plausible(cityLitersPer100Km) || !plausible(highwayLitersPer100Km) || !plausible(combinedLitersPer100Km)) return false
        val trusted = when (sourceIdentifier) {
            FuelEconomyVehicleClient.SOURCE_ID -> {
                val url = runCatching { sourceURL.toHttpUrl() }.getOrNull()
                sourceRecordID.length in 1..12 && sourceRecordID.all(Char::isDigit) && url != null && url.isHttps &&
                    url.host == FuelEconomyVehicleClient.TRUSTED_HOST && url.port == 443 && sourceURL.startsWith("https://${FuelEconomyVehicleClient.TRUSTED_HOST}/") &&
                    url.username.isEmpty() && url.password.isEmpty() && url.query == null && url.encodedPath == "/ws/rest/vehicle/$sourceRecordID"
            }
            NRCanVehicleClient.SOURCE_ID -> NRCanVehicleClient.hasTrustedEvidence(sourceRecordID, sourceURL, year, make, model, variant,
                engineDescription, transmission, type, cityLitersPer100Km, highwayLitersPer100Km, combinedLitersPer100Km)
            else -> false
        }
        if (!trusted) return false
        val lower = minOf(cityLitersPer100Km, highwayLitersPer100Km); val upper = maxOf(cityLitersPer100Km, highwayLitersPer100Km)
        return combinedLitersPer100Km in lower..upper
    }

    fun matched(profile: UserProfile): VerifiedVehicleSpecification? =
        takeIf {
            hasTrustedEvidence && profile.vehicle == VehicleType.VOITURE && profile.vehicleYear.trim().toIntOrNull() == year &&
                FuelText.normalized(profile.vehicleBrand) == FuelText.normalized(make) &&
                FuelText.normalized(profile.vehicleModel) == FuelText.normalized(model) && profile.fuelType == fuelType
        }

    val qualifiedSourceIdentifier get() = "$sourceIdentifier#$sourceRecordID"
    val officialSourceDisplayName get() = when (sourceIdentifier) {
        NRCanVehicleClient.SOURCE_ID -> "Ressources naturelles Canada"
        FuelEconomyVehicleClient.SOURCE_ID -> "FuelEconomy.gov"
        else -> sourceIdentifier
    }

    companion object {
        const val SCHEMA_VERSION = 1
        /** Équivalent de l'initialiseur faillible iOS. */
        fun verified(spec: VerifiedVehicleSpecification) = spec.takeIf { it.hasTrustedEvidence }
        private fun meaningful(v: String, max: Int) = v.trim().let { it.isNotEmpty() && it.length <= max && it.none(Char::isISOControl) }
        private fun plausible(v: Double) = v.isFinite() && v in 0.5..100.0
    }
}

internal object CatalogHttp {
    fun validQuery(value: String) = value.trim().let { it.isNotEmpty() && it.length <= 120 && it.none(Char::isISOControl) }
    fun validYear(year: Int) = year in 1984..(Year.now().value + 1)

    /** GET borné : taille maximale, hôte final vérifié (redirections comprises), type MIME attendu. */
    suspend fun get(client: OkHttpClient, url: HttpUrl, accept: String, maxBytes: Int, trusted: (HttpUrl) -> Boolean, mime: String): ByteArray =
        withContext(Dispatchers.IO) {
            val request = Request.Builder().url(url).get().header("Accept", accept).build()
            try {
                client.newCall(request).execute().use { response ->
                    val body = response.body ?: throw PublicVehicleCatalogException.InvalidResponse()
                    if (body.contentLength() > maxBytes) throw PublicVehicleCatalogException.ResponseTooLarge()
                    val bytes = body.source().let { src -> src.request(maxBytes + 1L); src.buffer.readByteArray(minOf(src.buffer.size, maxBytes + 1L)) }
                    if (bytes.size > maxBytes) throw PublicVehicleCatalogException.ResponseTooLarge()
                    if (!trusted(response.request.url)) throw PublicVehicleCatalogException.UntrustedResponse()
                    if (!response.isSuccessful) throw PublicVehicleCatalogException.ApiStatus(response.code)
                    val type = body.contentType()?.let { "${it.type}/${it.subtype}".lowercase() }
                    if (type != mime) throw PublicVehicleCatalogException.InvalidResponse()
                    bytes
                }
            } catch (e: IOException) { throw PublicVehicleCatalogException.Network(e) }
        }

    fun client(timeoutSec: Long) = OkHttpClient.Builder().callTimeout(timeoutSec, TimeUnit.SECONDS).build()
}

/** Miroir de `FuelEconomyVehicleClient` : n'envoie que l'année, la marque et le modèle saisis. */
class FuelEconomyVehicleClient(private val client: OkHttpClient = CatalogHttp.client(10)) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun fetchVariants(year: Int, make: String, model: String): List<FuelEconomyVehicleVariant> {
        if (!CatalogHttp.validYear(year) || !CatalogHttp.validQuery(make) || !CatalogHttp.validQuery(model)) throw PublicVehicleCatalogException.InvalidRequest()
        val url = BASE.newBuilder().addPathSegments("vehicle/menu/options").addQueryParameter("year", year.toString())
            .addQueryParameter("make", make.trim()).addQueryParameter("model", model.trim()).build()
        val root = parse(perform(url))
        val raw = root["menuItem"] ?: throw PublicVehicleCatalogException.InvalidResponse()
        val items = (raw as? JsonArray)?.toList() ?: listOf(raw)
        val variants = items.mapNotNull { item ->
            val o = item as? JsonObject ?: return@mapNotNull null
            val text = o.str("text") ?: return@mapNotNull null; val value = o.str("value") ?: return@mapNotNull null
            FuelEconomyVehicleVariant(value, text).takeIf { it.isValid }
        }.distinctBy { it.recordID }
        if (variants.isEmpty()) throw PublicVehicleCatalogException.InvalidResponse()
        return variants
    }

    suspend fun fetchSpecification(variant: FuelEconomyVehicleVariant, expectedYear: Int, expectedMake: String, expectedModel: String,
                                   retrievedAtMs: Long = System.currentTimeMillis()): VerifiedVehicleSpecification {
        if (!variant.isValid || variant.sourceIdentifier != SOURCE_ID || !CatalogHttp.validYear(expectedYear) ||
            !CatalogHttp.validQuery(expectedMake) || !CatalogHttp.validQuery(expectedModel)) throw PublicVehicleCatalogException.InvalidRequest()
        val url = BASE.newBuilder().addPathSegment("vehicle").addPathSegment(variant.recordID).build()
        val p = parse(perform(url))
        fun f(k: String) = p.str(k) ?: throw PublicVehicleCatalogException.InvalidResponse()
        if (f("id") != variant.recordID || f("year") != expectedYear.toString() ||
            FuelText.normalized(f("make")) != FuelText.normalized(expectedMake) || FuelText.normalized(f("model")) != FuelText.normalized(expectedModel))
            throw PublicVehicleCatalogException.IdentityMismatch()
        val fuel = fuelType(f("fuelType1"), p.str("atvType").orEmpty()) ?: throw PublicVehicleCatalogException.InvalidResponse()
        val city = f("city08").toDoubleOrNull(); val hwy = f("highway08").toDoubleOrNull(); val comb = f("comb08").toDoubleOrNull()
        if (city == null || hwy == null || comb == null || city <= 0 || hwy <= 0 || comb <= 0) throw PublicVehicleCatalogException.InvalidResponse()
        val engine = listOfNotNull(p.str("displ")?.takeIf { it.isNotEmpty() }?.let { "$it L" }, p.str("cylinders")?.takeIf { it.isNotEmpty() }?.let { "$it cyl" },
            p.str("eng_dscr")?.trim()?.takeIf { it.isNotEmpty() }).joinToString(" · ")
        return VerifiedVehicleSpecification.verified(VerifiedVehicleSpecification(
            sourceIdentifier = SOURCE_ID, sourceRecordID = f("id"), sourceURL = url.toString(), retrievedAtMs = retrievedAtMs, year = expectedYear,
            make = f("make"), model = f("model"), variant = variant.description, engineDescription = engine, transmission = p.str("trany").orEmpty(),
            fuelType = fuel.storage, cityLitersPer100Km = 235.214583 / city, highwayLitersPer100Km = 235.214583 / hwy, combinedLitersPer100Km = 235.214583 / comb
        )) ?: throw PublicVehicleCatalogException.InvalidResponse()
    }

    private suspend fun perform(url: HttpUrl): ByteArray {
        if (!isTrusted(url)) throw PublicVehicleCatalogException.InvalidRequest()
        return CatalogHttp.get(client, url, "application/json", MAX_BYTES, ::isTrusted, "application/json")
    }

    private fun parse(bytes: ByteArray): JsonObject = runCatching { json.parseToJsonElement(bytes.decodeToString()).jsonObject }
        .getOrElse { throw PublicVehicleCatalogException.InvalidResponse() }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content

    companion object {
        const val SOURCE_ID = "fueleconomy.gov.vehicle"
        const val TRUSTED_HOST = "www.fueleconomy.gov"
        const val MAX_BYTES = 1_000_000
        private val BASE = "https://www.fueleconomy.gov/ws/rest".toHttpUrl()

        fun isTrusted(url: HttpUrl) = url.isHttps && url.host == TRUSTED_HOST && url.port == 443 &&
            url.username.isEmpty() && url.password.isEmpty() && url.encodedPath.startsWith("/ws/rest/vehicle/")

        fun fuelType(primary: String, technology: String): VehicleFuelType? {
            val fuel = primary.lowercase(); val tech = technology.lowercase()
            if ("diesel" in fuel) return if ("hybrid" in tech) VehicleFuelType.DIESEL_HYBRID else VehicleFuelType.DIESEL
            if (listOf("gasoline", "regular", "premium", "midgrade").any { it in fuel })
                return if ("hybrid" in tech || "electricity" in fuel) VehicleFuelType.GASOLINE_HYBRID else VehicleFuelType.GASOLINE
            return null
        }
    }
}

/** Miroir de `LocalizedVehicleCatalogClient` : profil canadien → RNCan, autres → FuelEconomy.gov. */
class LocalizedVehicleCatalogClient(
    private val fuelEconomy: FuelEconomyVehicleClient = FuelEconomyVehicleClient(),
    private val nrcan: NRCanVehicleClient = NRCanVehicleClient()
) {
    suspend fun fetchVariants(country: String, year: Int, make: String, model: String, expectedFuelType: VehicleFuelType?) =
        if (country == "CA") nrcan.fetchVariants(year, make, model, expectedFuelType) else fuelEconomy.fetchVariants(year, make, model)

    suspend fun fetchSpecification(variant: FuelEconomyVehicleVariant, year: Int, make: String, model: String, expectedFuelType: VehicleFuelType?) =
        when (variant.sourceIdentifier) {
            NRCanVehicleClient.SOURCE_ID -> nrcan.fetchSpecification(variant, year, make, model, expectedFuelType)
            FuelEconomyVehicleClient.SOURCE_ID -> fuelEconomy.fetchSpecification(variant, year, make, model)
            else -> throw PublicVehicleCatalogException.InvalidRequest()
        }

    companion object { fun preferredSourceIdentifier(country: String) = if (country == "CA") NRCanVehicleClient.SOURCE_ID else FuelEconomyVehicleClient.SOURCE_ID }
}

/** Miroir de `NRCanVehicleClient` : fichier public chargé par année, jamais avec la position. */
class NRCanVehicleClient(private val client: OkHttpClient = CatalogHttp.client(15)) {
    private class Source(val years: IntRange, val resourceID: String, val filename: String) {
        val canonicalURL get() = "https://open.canada.ca/data/dataset/$DATASET/resource/$resourceID/download/$filename"
        val blobPath get() = "/opengovprod/resources/$resourceID/$filename"
    }

    internal data class Row(val year: Int, val make: String, val fullModel: String, val engineSize: Double, val cylinders: Int,
                            val transmission: String, val fuelType: VehicleFuelType, val city: Double, val highway: Double, val combined: Double) {
        val engineDescription: String get() {
            val nf = NumberFormat.getNumberInstance().apply { minimumFractionDigits = 0; maximumFractionDigits = 1 }
            return "${nf.format(engineSize)} L · $cylinders cyl"
        }
    }

    suspend fun fetchVariants(year: Int, make: String, model: String, expectedFuelType: VehicleFuelType? = null): List<FuelEconomyVehicleVariant> {
        val (source, rows) = matchingRows(year, make, model, expectedFuelType)
        val variants = rows.map { r ->
            FuelEconomyVehicleVariant(recordID(source.canonicalURL, r.year, make, model, r.fullModel, r.engineDescription, r.transmission, r.fuelType, r.city, r.highway, r.combined),
                "${r.fullModel} · ${r.engineDescription} · ${r.transmission}", SOURCE_ID)
        }.distinctBy { it.recordID }
        if (variants.isEmpty()) throw PublicVehicleCatalogException.InvalidResponse()
        return variants
    }

    suspend fun fetchSpecification(variant: FuelEconomyVehicleVariant, year: Int, make: String, model: String,
                                   expectedFuelType: VehicleFuelType? = null, retrievedAtMs: Long = System.currentTimeMillis()): VerifiedVehicleSpecification {
        if (!variant.isValid || variant.sourceIdentifier != SOURCE_ID) throw PublicVehicleCatalogException.InvalidRequest()
        val (source, rows) = matchingRows(year, make, model, expectedFuelType)
        val r = rows.firstOrNull {
            recordID(source.canonicalURL, it.year, make, model, it.fullModel, it.engineDescription, it.transmission, it.fuelType, it.city, it.highway, it.combined) == variant.recordID
        } ?: throw PublicVehicleCatalogException.IdentityMismatch()
        return VerifiedVehicleSpecification.verified(VerifiedVehicleSpecification(
            sourceIdentifier = SOURCE_ID, sourceRecordID = variant.recordID, sourceURL = source.canonicalURL, retrievedAtMs = retrievedAtMs, year = r.year,
            make = make.trim(), model = model.trim(), variant = r.fullModel, engineDescription = r.engineDescription, transmission = r.transmission,
            fuelType = r.fuelType.storage, cityLitersPer100Km = r.city, highwayLitersPer100Km = r.highway, combinedLitersPer100Km = r.combined
        )) ?: throw PublicVehicleCatalogException.InvalidResponse()
    }

    private suspend fun matchingRows(year: Int, make: String, model: String, expected: VehicleFuelType?): Pair<Source, List<Row>> {
        val source = source(year)
        if (source == null || !CatalogHttp.validQuery(make) || !CatalogHttp.validQuery(model) || expected == VehicleFuelType.ELECTRIC) throw PublicVehicleCatalogException.InvalidRequest()
        val data = CatalogHttp.get(client, source.canonicalURL.toHttpUrl(), "text/csv", MAX_BYTES, { isTrusted(it, source) }, "text/csv")
        val rows = withContext(Dispatchers.Default) { parseRows(data.decodeToString()) }.filter {
            it.year == year && FuelText.normalized(it.make) == FuelText.normalized(make) && matchesModel(it.fullModel, model) && (expected == null || it.fuelType == expected)
        }
        if (rows.isEmpty()) throw PublicVehicleCatalogException.InvalidResponse()
        return source to rows
    }

    companion object {
        const val SOURCE_ID = "nrcan.fuel-consumption-ratings"
        const val MAX_BYTES = 1_500_000
        private const val DATASET = "98f1a129-f628-4ce4-b24d-6f16bf24dd64"
        private val sources = listOf(
            Source(1995..2014, "42495676-28b7-40f3-b0e0-3d7fe005ca56", "my1995-2014-fuel-consumption-ratings-5-cycle.csv"),
            Source(2015..2024, "c98b9dc8-b23f-4cd8-8b19-e892da1e4688", "my2015-2024-fuel-consumption-ratings.csv"),
            Source(2025..2025, "d589f2bc-9a85-4f65-be2f-20f17debfcb1", "my2025-fuel-consumption-ratings.csv"),
            Source(2026..2026, "9df1b18d-d036-4783-a61c-99f1f75b3ac5", "my2026-fuel-consumption-ratings.csv")
        )
        private val HEADERS = listOf("Model year", "Make", "Model", "Vehicle class", "Engine size (L)", "Cylinders", "Transmission",
            "Fuel type", "City (L/100 km)", "Highway (L/100 km)", "Combined (L/100 km)")

        private fun source(year: Int) = sources.firstOrNull { year in it.years }

        fun isValidRecordID(value: String) = value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' }

        fun hasTrustedEvidence(recordId: String, sourceURL: String, year: Int, make: String, model: String, variant: String, engine: String,
                               transmission: String, fuelType: VehicleFuelType, city: Double, highway: Double, combined: Double): Boolean {
            val source = source(year) ?: return false
            if (sourceURL != source.canonicalURL) return false
            return recordId == recordID(sourceURL, year, make, model, variant, engine, transmission, fuelType, city, highway, combined)
        }

        /** SHA-256 des champs séparés par U+001F ; les doubles par leur motif binaire hexadécimal, comme iOS. */
        internal fun recordID(url: String, year: Int, make: String, model: String, variant: String, engine: String, transmission: String,
                              fuelType: VehicleFuelType, city: Double, highway: Double, combined: Double): String {
            fun bits(d: Double) = java.lang.Long.toHexString(java.lang.Double.doubleToRawLongBits(d))
            val fields = listOf(url, year.toString(), make.trim(), model.trim(), variant, engine, transmission, fuelType.storage, bits(city), bits(highway), bits(combined))
            return MessageDigest.getInstance("SHA-256").digest(fields.joinToString("\u001f").toByteArray()).joinToString("") { "%02x".format(it) }
        }

        private fun isTrusted(url: HttpUrl, source: Source): Boolean {
            if (!url.isHttps || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty()) return false
            if (url.host == "open.canada.ca") return url.toString() == source.canonicalURL
            return url.host == "opencanada.blob.core.windows.net" && url.encodedPath == source.blobPath
        }

        internal fun parseRows(text: String): List<Row> {
            val table = parseCSV(text)
            val header = table.firstOrNull() ?: throw PublicVehicleCatalogException.InvalidResponse()
            if (header.size < HEADERS.size) throw PublicVehicleCatalogException.InvalidResponse()
            val normalized = header.mapIndexed { i, v -> if (i == 0) v.replace("\uFEFF", "") else v }
            if (normalized.take(HEADERS.size) != HEADERS) throw PublicVehicleCatalogException.InvalidResponse()
            return table.drop(1).mapNotNull { c ->
                if (c.size < HEADERS.size) return@mapNotNull null
                val year = c[0].toIntOrNull(); val engine = c[4].toDoubleOrNull(); val cyl = c[5].toIntOrNull()
                val fuel = fuelType(c[7], c[2]); val city = c[8].toDoubleOrNull(); val hwy = c[9].toDoubleOrNull(); val comb = c[10].toDoubleOrNull()
                if (year == null || engine == null || cyl == null || engine !in 0.1..20.0 || cyl !in 1..24 ||
                    !meaningful(c[1], 80) || !meaningful(c[2], 160) || !meaningful(c[6], 80) || fuel == null ||
                    city == null || hwy == null || comb == null || !plausible(city) || !plausible(hwy) || !plausible(comb) ||
                    comb < minOf(city, hwy) || comb > maxOf(city, hwy)) return@mapNotNull null
                Row(year, c[1], c[2], engine, cyl, c[6], fuel, city, hwy, comb)
            }
        }

        internal fun parseCSV(text: String): List<List<String>> {
            val rows = mutableListOf<List<String>>(); var row = mutableListOf<String>(); val field = StringBuilder(); var quoted = false
            var i = 0
            while (i < text.length) {
                val ch = text[i]
                when {
                    ch == '"' -> if (quoted && i + 1 < text.length && text[i + 1] == '"') { field.append('"'); i++ } else quoted = !quoted
                    ch == ',' && !quoted -> { row.add(field.toString()); field.clear() }
                    (ch == '\n' || ch == '\r') && !quoted -> {
                        if (ch == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                        row.add(field.toString()); if (!row.all { it.isEmpty() }) rows.add(row)
                        row = mutableListOf(); field.clear()
                    }
                    else -> field.append(ch)
                }
                i++
            }
            if (field.isNotEmpty() || row.isNotEmpty()) { row.add(field.toString()); rows.add(row) }
            if (quoted) throw PublicVehicleCatalogException.InvalidResponse()
            return rows
        }

        internal fun matchesModel(candidate: String, expected: String): Boolean {
            val c = FuelText.folded(candidate); val e = FuelText.folded(expected)
            if (c != e && !c.startsWith("$e ")) return false
            if (c == e) return true
            val suffix = c.drop(e.length + 1)
            val allowed = listOf("awd", "4wd", "4x4", "2wd", "hybrid", "hatchback", "sedan", "coupe", "convertible", "wagon")
            return suffix.startsWith("(") || allowed.any { suffix == it || suffix.startsWith("$it ") || suffix.startsWith("$it(") }
        }

        private fun fuelType(code: String, model: String): VehicleFuelType? {
            val hybrid = " hybrid" in FuelText.folded(model)
            return when (code.trim().uppercase()) {
                "X", "Z" -> if (hybrid) VehicleFuelType.GASOLINE_HYBRID else VehicleFuelType.GASOLINE
                "D" -> if (hybrid) VehicleFuelType.DIESEL_HYBRID else VehicleFuelType.DIESEL
                else -> null
            }
        }

        private fun meaningful(v: String, max: Int) = v.trim().let { it.isNotEmpty() && it.length <= max && it.none(Char::isISOControl) }
        private fun plausible(v: Double) = v.isFinite() && v in 0.5..100.0
    }
}
