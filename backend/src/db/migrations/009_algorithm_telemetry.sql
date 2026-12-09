CREATE TABLE IF NOT EXISTS collision_shadow_telemetry (
  id uuid PRIMARY KEY,
  received_at timestamptz NOT NULL DEFAULT now(),
  platform text NOT NULL CHECK (platform IN ('ios', 'android')),
  app_version text NOT NULL,
  algorithm_version text NOT NULL,
  vehicle_type text NOT NULL CHECK (vehicle_type IN ('moto', 'voiture', 'velo')),
  predicted_prob double precision NOT NULL,
  severity_tier text NOT NULL CHECK (severity_tier IN ('ignored', 'review', 'critical')),
  gps_dropout_post boolean NOT NULL DEFAULT false,
  review_label text,
  features jsonb NOT NULL
);

CREATE INDEX IF NOT EXISTS collision_shadow_telemetry_received_at_idx
  ON collision_shadow_telemetry (received_at DESC);
