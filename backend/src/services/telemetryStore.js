import { pool } from "../db/pool.js";

/**
 * Creates a PostgreSQL-backed store for collision shadow telemetry,
 * falling back to an in-memory store when no database pool is configured.
 */
export function createTelemetryStore(database = pool) {
  if (!database) {
    return createMemoryTelemetryStore();
  }

  return {
    async createCollisionShadow(entry) {
      await database.query(
        `
        INSERT INTO collision_shadow_telemetry (
          id,
          platform,
          app_version,
          algorithm_version,
          vehicle_type,
          predicted_prob,
          severity_tier,
          gps_dropout_post,
          review_label,
          features
        )
        VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10::jsonb)
        ON CONFLICT (id) DO NOTHING
        `,
        [
          entry.id,
          entry.platform,
          entry.appVersion,
          entry.algorithmVersion,
          entry.vehicleType,
          entry.predictedProb,
          entry.severityTier,
          entry.gpsDropoutPost,
          entry.reviewLabel ?? null,
          JSON.stringify(entry.features)
        ]
      );
    },

    async findCollisionShadowById(id) {
      const result = await database.query(
        `
        SELECT
          id,
          received_at,
          platform,
          app_version,
          algorithm_version,
          vehicle_type,
          predicted_prob,
          severity_tier,
          gps_dropout_post,
          review_label,
          features
        FROM collision_shadow_telemetry
        WHERE id = $1
        `,
        [id]
      );

      const row = result.rows[0];
      if (!row) {
        return null;
      }

      return {
        id: row.id,
        receivedAt: row.received_at,
        platform: row.platform,
        appVersion: row.app_version,
        algorithmVersion: row.algorithm_version,
        vehicleType: row.vehicle_type,
        predictedProb: row.predicted_prob,
        severityTier: row.severity_tier,
        gpsDropoutPost: row.gps_dropout_post,
        reviewLabel: row.review_label,
        features: row.features
      };
    }
  };
}

/**
 * Creates an in-memory store for collision shadow telemetry unit tests
 * and local runs without PostgreSQL.
 */
export function createMemoryTelemetryStore() {
  const records = new Map();

  return {
    records,

    async createCollisionShadow(entry) {
      if (records.has(entry.id)) {
        return;
      }
      records.set(entry.id, {
        id: entry.id,
        receivedAt: new Date().toISOString(),
        platform: entry.platform,
        appVersion: entry.appVersion,
        algorithmVersion: entry.algorithmVersion,
        vehicleType: entry.vehicleType,
        predictedProb: entry.predictedProb,
        severityTier: entry.severityTier,
        gpsDropoutPost: entry.gpsDropoutPost,
        reviewLabel: entry.reviewLabel ?? null,
        features: structuredClone(entry.features)
      });
    },

    async findCollisionShadowById(id) {
      return records.get(id) ?? null;
    }
  };
}
