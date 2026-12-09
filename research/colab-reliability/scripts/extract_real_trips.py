#!/usr/bin/env python3
"""Extract and ENU-anonymize real Viim trips from the QA SQLite database."""

import json
import math
import sqlite3
from pathlib import Path

DB_PATH = Path(
    "/Users/lookasbrook/05_Dev/apps/Viim-ios/qa/artifacts/"
    "s1-20260718-user-reported-partial-trip/container/Library/Application Support/Viim.sqlite"
)
OUT_PATH = Path(
    "/Users/lookasbrook/05_Dev/apps/Viim-ios/research/colab-reliability/data/real_trips_anonymized.json"
)

EARTH_RADIUS_M = 6_371_000.0


def latlon_to_local_enu(lat: float, lon: float, lat0: float, lon0: float) -> tuple[float, float]:
    """Project (lat, lon) onto local tangent plane (east_m, north_m) relative to (lat0, lon0)."""
    dlat = math.radians(lat - lat0)
    dlon = math.radians(lon - lon0)
    cos_lat0 = math.cos(math.radians(lat0))
    east_m = EARTH_RADIUS_M * dlon * cos_lat0
    north_m = EARTH_RADIUS_M * dlat
    return east_m, north_m


def main() -> None:
    if not DB_PATH.exists():
        raise FileNotFoundError(f"Database not found: {DB_PATH}")

    conn = sqlite3.connect(str(DB_PATH))
    conn.row_factory = sqlite3.Row
    cur = conn.cursor()

    rows = cur.execute(
        """
        SELECT Z_PK, ZID, ZVEHICLETYPE, ZROLE, ZSTARTDATE, ZENDDATE,
               ZDURATIONSEC, ZACTIVEDURATIONSEC, ZSTATIONARYTAILSEC,
               ZDISTANCEKM, ZAVGSPEEDKMH, ZMAXSPEEDKMH,
               ZSCORE, ZSCOREVITESSE, ZSCOREFLUIDITE, ZSCOREECO, ZSCOREVIGILANCE,
               ZQUALITYSCORE, ZQUALITYCONFIDENCE, ZQUALITYREASONCODES,
               ZGPSACCURACYAVG, ZGPSACCURACYP95,
               ZVALIDSEGMENTCOUNT, ZREJECTEDSEGMENTCOUNT,
               ZMAXSAMPLEGAPSEC, ZP95SAMPLEGAPSEC, ZCOVERAGERATIO, ZBURSTCOUNT,
               ZFUELLITERS, ZFUELFCFA, ZPOLYLINE
        FROM ZTRIP
        ORDER BY Z_PK ASC
        """
    ).fetchall()

    trips = []
    for row in rows:
        raw_pts = json.loads(row["ZPOLYLINE"]) if row["ZPOLYLINE"] else []
        valid_coords = [
            pt for pt in raw_pts
            if isinstance(pt.get("latitude"), (int, float))
            and isinstance(pt.get("longitude"), (int, float))
            and math.isfinite(pt["latitude"])
            and math.isfinite(pt["longitude"])
        ]
        if valid_coords:
            lat0 = float(valid_coords[0]["latitude"])
            lon0 = float(valid_coords[0]["longitude"])
        else:
            lat0, lon0 = 0.0, 0.0

        t0 = min((float(pt["timestamp"]) for pt in raw_pts if "timestamp" in pt), default=0.0)
        anonymized_points = []
        for pt in raw_pts:
            lat = float(pt["latitude"])
            lon = float(pt["longitude"])
            x_m, y_m = latlon_to_local_enu(lat, lon, lat0, lon0)
            ts = float(pt["timestamp"])
            rec = pt.get("receivedAt")
            anonymized_points.append({
                "t_rel": round(ts - t0, 4),
                "received_t_rel": round(float(rec) - t0, 4) if rec is not None else None,
                "x_m": round(x_m, 4),
                "y_m": round(y_m, 4),
                "speed_kmh": float(pt.get("speedKmh", -1.0)),
                "h_acc": float(pt.get("horizontalAccuracy", -1.0)),
                "s_acc": float(pt["speedAccuracy"]) if "speedAccuracy" in pt and pt["speedAccuracy"] is not None else -1.0,
                "alt_m": float(pt["altitudeMeters"]) if pt.get("altitudeMeters") is not None else None,
                "v_acc": float(pt["verticalAccuracy"]) if pt.get("verticalAccuracy") is not None else -1.0,
            })

        trips.append({
            "trip_index": int(row["Z_PK"]),
            "vehicle_type": row["ZVEHICLETYPE"],
            "role": row["ZROLE"],
            "duration_sec": int(row["ZDURATIONSEC"] or 0),
            "active_duration_sec": int(row["ZACTIVEDURATIONSEC"] or 0),
            "stationary_tail_sec": int(row["ZSTATIONARYTAILSEC"] or 0),
            "stored_distance_km": float(row["ZDISTANCEKM"] or 0.0),
            "stored_avg_speed_kmh": float(row["ZAVGSPEEDKMH"] or 0.0),
            "stored_max_speed_kmh": float(row["ZMAXSPEEDKMH"] or 0.0),
            "stored_score": row["ZSCORE"],
            "stored_score_vitesse": row["ZSCOREVITESSE"],
            "stored_score_fluidite": row["ZSCOREFLUIDITE"],
            "stored_score_eco": row["ZSCOREECO"],
            "stored_quality_score": row["ZQUALITYSCORE"],
            "stored_quality_confidence": row["ZQUALITYCONFIDENCE"],
            "stored_quality_reasons": row["ZQUALITYREASONCODES"],
            "stored_gps_acc_avg": row["ZGPSACCURACYAVG"],
            "stored_gps_acc_p95": row["ZGPSACCURACYP95"],
            "stored_valid_segments": row["ZVALIDSEGMENTCOUNT"],
            "stored_rejected_segments": row["ZREJECTEDSEGMENTCOUNT"],
            "stored_max_gap_sec": row["ZMAXSAMPLEGAPSEC"],
            "stored_coverage_ratio": row["ZCOVERAGERATIO"],
            "point_count": len(anonymized_points),
            "points": anonymized_points,
        })

    OUT_PATH.parent.mkdir(parents=True, exist_ok=True)
    with OUT_PATH.open("w", encoding="utf-8") as f:
        json.dump({"trip_count": len(trips), "trips": trips}, f, indent=2)

    print(f"Extracted and anonymized {len(trips)} trips -> {OUT_PATH} ({OUT_PATH.stat().st_size} bytes)")
    for t in trips:
        print(
            f"  Trip #{t['trip_index']:2d} [{t['vehicle_type']}]: {t['point_count']:4d} pts | "
            f"{t['stored_distance_km']:5.2f} km | max={t['stored_max_speed_kmh']:6.1f} km/h | "
            f"q={t['stored_quality_score']} ({t['stored_quality_confidence']}, {t['stored_quality_reasons']})"
        )


if __name__ == "__main__":
    main()
