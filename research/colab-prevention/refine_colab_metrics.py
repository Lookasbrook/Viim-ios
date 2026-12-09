#!/usr/bin/env python3
"""Second-pass exact refinement on already-downloaded Colab CSVs (zero network re-fetch)."""
import json
import math
import os
import numpy as np
import pandas as pd
from sklearn.cluster import DBSCAN

OUT_DIR = "/content/viim_prevention_results"
EARTH_R_M = 6371000.0


def haversine_m(lat1, lon1, lat2, lon2):
    p1, l1, p2, l2 = map(math.radians, [lat1, lon1, lat2, lon2])
    dp = p2 - p1
    dl = l2 - l1
    a = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * EARTH_R_M * math.asin(min(1.0, math.sqrt(max(0.0, a))))


def smooth_circular_24h(counts):
    arr = np.array(counts, dtype=float)
    if arr.sum() <= 0:
        return [1.0] * 24
    padded = np.r_[arr[-1], arr, arr[0]]
    sm = 0.2 * padded[:-2] + 0.6 * padded[1:-1] + 0.2 * padded[2:]
    mean = sm.mean()
    return [round(float(x / mean), 4) for x in sm] if mean > 0 else [1.0] * 24


def extract_clusters(df_pts, weights, moto_mask, city, street_cols, eps_m=120.0, min_samples=15, min_spacing_m=1200.0, top_k=10):
    coords_rad = np.radians(df_pts[["lat", "lon"]].to_numpy())
    labels = DBSCAN(eps=eps_m / EARTH_R_M, min_samples=min_samples, metric="haversine", algorithm="ball_tree").fit_predict(coords_rad)
    clusters = []
    for lb in [x for x in np.unique(labels) if x != -1]:
        m = labels == lb
        sub = df_pts[m]
        w = weights[m]
        mf = moto_mask[m]
        clat = float(np.average(sub["lat"], weights=np.maximum(w, 1.0)))
        clon = float(np.average(sub["lon"], weights=np.maximum(w, 1.0)))
        parts = []
        for col in street_cols:
            if col in sub.columns:
                vals = [str(v).strip().title() for v in sub[col].dropna() if str(v).strip() not in {"", "nan", "None", "Inconnu", "Non Précisé"}]
                if vals:
                    top_s = pd.Series(vals).value_counts().index[0]
                    if top_s not in parts:
                        parts.append(top_s)
        street_label = " / ".join(parts) if parts else f"Carrefour {city}"
        clusters.append({
            "city": city,
            "lat": round(clat, 6),
            "lon": round(clon, 6),
            "total_collisions": int(len(sub)),
            "severe_or_fatal": int((w >= 5).sum()),
            "fatal": int((w >= 10).sum()),
            "moto_collisions": int(mf.sum()),
            "moto_share": round(float(mf.sum()) / max(1, len(sub)), 4),
            "severity_score": round(float(w.sum()), 1),
            "street_label": street_label,
        })
    clusters.sort(key=lambda c: c["severity_score"], reverse=True)
    selected = []
    for c in clusters:
        if all(haversine_m(c["lat"], c["lon"], s["lat"], s["lon"]) >= min_spacing_m for s in selected):
            selected.append(c)
            if len(selected) >= top_k:
                break
    return selected


# 1. Montreal SPVM
mtl = pd.read_csv(os.path.join(OUT_DIR, "montreal_collisions.csv"), low_memory=False)
mtl.columns = [c.strip().strip('"').strip() for c in mtl.columns]
mtl["lat"] = pd.to_numeric(mtl["LOC_LAT"], errors="coerce")
mtl["lon"] = pd.to_numeric(mtl["LOC_LONG"], errors="coerce")
mtl_v = mtl[mtl["lat"].between(45.35, 45.75) & mtl["lon"].between(-74.05, -73.40)].copy()

g_str = mtl_v["GRAVITE"].astype(str).str.lower()
mtl_w = np.ones(len(mtl_v), dtype=float)
mtl_w[g_str.str.contains("léger|leger", regex=True)] = 2.0
mtl_w[g_str.str.contains("grave", regex=True)] = 5.0
mtl_w[g_str.str.contains("mortel", regex=True)] = 10.0

mtl_moto = ((pd.to_numeric(mtl_v["nb_motocyclette"], errors="coerce").fillna(0) + pd.to_numeric(mtl_v["nb_cyclomoteur"], errors="coerce").fillna(0)) > 0).to_numpy()
mtl_car = (pd.to_numeric(mtl_v["nb_automobile_camion_leger"], errors="coerce").fillna(0) > 0).to_numpy()
mtl_car_only = mtl_car & (~mtl_moto)

# Hour from HEURE_ACCDN (often "16:00:00-16:59:00" or "16:00-16:59")
def parse_hr(s):
    if pd.isna(s):
        return None
    st = str(s).strip()
    digits = "".join(c for c in st.split(":")[0] if c.isdigit())
    if not digits:
        return None
    h = int(digits[:2])
    return h if 0 <= h <= 23 else None

mtl_h = mtl_v["HEURE_ACCDN"].map(parse_hr)
mtl_h_moto = [0.0] * 24
mtl_h_car = [0.0] * 24
for h, is_m, is_c, w in zip(mtl_h, mtl_moto, mtl_car_only, mtl_w):
    if h is not None and not pd.isna(h):
        hi = int(h)
        if is_m:
            mtl_h_moto[hi] += w
        elif is_c:
            mtl_h_car[hi] += w

mtl_injury = mtl_w >= 2.0
mtl_clusters = extract_clusters(mtl_v[mtl_injury], mtl_w[mtl_injury], mtl_moto[mtl_injury], "Montréal", ["RUE_ACCDN", "ACCDN_PRES_DE"], eps_m=110.0, min_samples=25, min_spacing_m=1100.0, top_k=10)

# 2. Toronto KSI
tor = pd.read_csv(os.path.join(OUT_DIR, "toronto_ksi.csv"), low_memory=False)
tor.columns = [c.strip().strip('"').strip() for c in tor.columns]
tor["lat"] = pd.to_numeric(tor["latitude"], errors="coerce")
tor["lon"] = pd.to_numeric(tor["longitude"], errors="coerce")
tor_v = tor[tor["lat"].between(43.55, 43.90) & tor["lon"].between(-79.70, -79.05)].copy()

tor_v["is_moto_row"] = (
    tor_v["vehtype"].astype(str).str.lower().str.contains("motorcycle|moped", regex=True) |
    tor_v["motorcyclist"].astype(str).str.strip().str.lower().isin({"yes", "1", "true", "o"})
)
tor_v["is_aggr_row"] = tor_v["aggressive"].astype(str).str.strip().str.lower().isin({"yes", "1", "true"})
tor_v["is_red_row"] = tor_v["red_light"].astype(str).str.strip().str.lower().isin({"yes", "1", "true"})
tor_agg = tor_v.groupby("collision_id", as_index=False).agg({
    "lat": "first", "lon": "first", "acclass": "first", "accdate": "first",
    "stname1": "first", "stname2": "first", "light": "first", "rdsfcond": "first",
    "is_moto_row": "any",
    "is_aggr_row": "any",
    "is_red_row": "any",
})
tor_ac = tor_agg["acclass"].astype(str).str.lower()
tor_w = np.full(len(tor_agg), 5.0, dtype=float)
tor_w[tor_ac.str.contains("fatal", regex=True)] = 10.0
tor_moto = tor_agg["is_moto_row"].to_numpy()
tor_car = ~tor_moto
tor_clusters = extract_clusters(tor_agg, tor_w, tor_moto, "Toronto", ["stname1", "stname2"], eps_m=130.0, min_samples=10, min_spacing_m=1500.0, top_k=8)

tor_dt = pd.to_datetime(tor_agg["accdate"], errors="coerce")
tor_h_moto = [0.0] * 24
tor_h_car = [0.0] * 24
for dt_v, is_m, w in zip(tor_dt, tor_moto, tor_w):
    if not pd.isna(dt_v) and dt_v.hour != 0:
        hi = int(dt_v.hour)
        if is_m:
            tor_h_moto[hi] += w
        else:
            tor_h_car[hi] += w

# 3. SAAQ Quebec
saaq = pd.read_csv(os.path.join(OUT_DIR, "saaq_quebec.csv"), low_memory=False)
saaq.columns = [c.strip().strip('"').strip() for c in saaq.columns]
sg = saaq["GRAVITE"].astype(str).str.lower()
saaq_sev = sg.str.contains("grave|mortel", regex=True).to_numpy()
saaq_fat = sg.str.contains("mortel", regex=True).to_numpy()
saaq_moto = (saaq["IND_MOTO_CYCLO"].astype(str).str.strip() == "O").to_numpy()
saaq_car = ((saaq["IND_AUTO_CAMION_LEGER"].astype(str).str.strip() == "O") & (~saaq_moto)).to_numpy()

# Parse 4-hour block '00:00:00-03:59:00' -> distribute equally across its 4 hours
saaq_h_moto = [0.0] * 24
saaq_h_car = [0.0] * 24
for hr_s, is_m, is_c, sev in zip(saaq["HR_ACCDN"], saaq_moto, saaq_car, saaq_sev):
    if pd.isna(hr_s):
        continue
    try:
        start_h = int(str(hr_s).strip()[:2])
        if 0 <= start_h <= 20:
            w = (5.0 if sev else 1.0) / 4.0
            for offset in range(4):
                if is_m:
                    saaq_h_moto[start_h + offset] += w
                elif is_c:
                    saaq_h_car[start_h + offset] += w
    except Exception:
        pass

saaq_qc_rows = int(saaq["REG_ADM"].astype(str).str.contains("03|Capitale", regex=True).sum())
saaq_moto_fat = float(saaq_fat[saaq_moto].mean())
saaq_car_fat = float(saaq_fat[saaq_car].mean())
saaq_moto_sev = float(saaq_sev[saaq_moto].mean())
saaq_car_sev = float(saaq_sev[saaq_car].mean())

# Combined empirical 24h risk curves (MTL hourly exact + 0.5x SAAQ 4h smoothed + TOR)
comb_moto_h = np.array(mtl_h_moto) + np.array(tor_h_moto) + 0.5 * np.array(saaq_h_moto)
comb_car_h = np.array(mtl_h_car) + np.array(tor_h_car) + 0.5 * np.array(saaq_h_car)
hourly_risk_moto = smooth_circular_24h(comb_moto_h)
hourly_risk_voiture = smooth_circular_24h(comb_car_h)

# Load existing draft_pack to keep Burkina OSM & Quebec City OSM coordinates intact, replace CA clusters & risk curves
with open(os.path.join(OUT_DIR, "colab_prevention_pack_draft.json"), "r", encoding="utf-8") as f:
    draft = json.load(f)
with open(os.path.join(OUT_DIR, "colab_traffic_metrics.json"), "r", encoding="utf-8") as f:
    metrics = json.load(f)

bf_and_qc = [z for z in draft["zones"] if z["country"] == "BF" or z["city"] == "Québec"]
new_ca_clusters = []
for idx, c in enumerate(mtl_clusters, start=1):
    new_ca_clusters.append({
        "id": f"ca_mtl_cluster_{idx}",
        "country": "CA",
        "city": "Montréal",
        "title": f"Montréal — {c['street_label']}",
        "zone_type": "urban_cluster",
        "latitude": c["lat"],
        "longitude": c["lon"],
        "radius_meters": 280 if idx <= 4 else 240,
        "severity": "critical" if idx <= 3 else ("high" if idx <= 7 else "medium"),
        "observed_collisions": c["total_collisions"],
        "severe_or_fatal_count": c["severe_or_fatal"],
        "moto_share": c["moto_share"],
        "source": f"SPVM / Données Montréal ({c['total_collisions']} collisions avec blessés, DBSCAN)",
    })
for idx, c in enumerate(tor_clusters, start=1):
    new_ca_clusters.append({
        "id": f"ca_tor_cluster_{idx}",
        "country": "CA",
        "city": "Toronto",
        "title": f"Toronto — {c['street_label']}",
        "zone_type": "urban_cluster",
        "latitude": c["lat"],
        "longitude": c["lon"],
        "radius_meters": 300 if idx <= 3 else 260,
        "severity": "critical" if idx <= 3 else "high",
        "observed_collisions": c["total_collisions"],
        "severe_or_fatal_count": c["severe_or_fatal"],
        "moto_share": c["moto_share"],
        "source": f"Toronto Police Service KSI ({c['total_collisions']} événements graves/mortels, DBSCAN)",
    })

draft["zones"] = bf_and_qc + new_ca_clusters
draft["risk_model"]["hourly_risk_moto"] = hourly_risk_moto
draft["risk_model"]["hourly_risk_voiture"] = hourly_risk_voiture
draft["risk_model"]["moto_severity_multiplier"] = round(saaq_moto_sev / max(1e-6, saaq_car_sev), 2)

metrics["datasets"]["montreal_spvm"].update({
    "moto_collisions": int(mtl_moto.sum()),
    "car_only_collisions": int(mtl_car_only.sum()),
    "moto_severe_or_fatal_rate": round(float((mtl_w[mtl_moto] >= 5).mean()), 5),
    "car_severe_or_fatal_rate": round(float((mtl_w[mtl_car_only] >= 5).mean()), 5),
    "moto_to_car_severity_ratio": round(float((mtl_w[mtl_moto] >= 5).mean()) / max(1e-6, float((mtl_w[mtl_car_only] >= 5).mean())), 2),
})
metrics["datasets"]["toronto_ksi"].update({
    "unique_ksi_events": int(len(tor_agg)),
    "moto_ksi_events": int(tor_moto.sum()),
    "car_only_ksi_events": int(tor_car.sum()),
    "moto_fatal_rate_within_ksi": round(float((tor_w[tor_moto] >= 10).mean()), 5) if tor_moto.sum() > 0 else 0.0,
    "car_fatal_rate_within_ksi": round(float((tor_w[tor_car] >= 10).mean()), 5) if tor_car.sum() > 0 else 0.0,
    "aggressive_driving_share_ksi": round(float(tor_agg["is_aggr_row"].mean()), 4),
    "red_light_share_ksi": round(float(tor_agg["is_red_row"].mean()), 4),
})
metrics["datasets"]["quebec_saaq"].update({
    "capitale_nationale_rows": saaq_qc_rows,
    "moto_collisions": int(saaq_moto.sum()),
    "car_only_collisions": int(saaq_car.sum()),
    "moto_severe_or_fatal_rate": round(saaq_moto_sev, 5),
    "car_severe_or_fatal_rate": round(saaq_car_sev, 5),
    "moto_fatal_rate": round(saaq_moto_fat, 5),
    "car_fatal_rate": round(saaq_car_fat, 5),
    "moto_to_car_fatality_ratio": round(saaq_moto_fat / max(1e-6, saaq_car_fat), 2),
    "moto_to_car_severity_ratio": round(saaq_moto_sev / max(1e-6, saaq_car_sev), 2),
})
metrics["hourly_risk_moto"] = hourly_risk_moto
metrics["hourly_risk_voiture"] = hourly_risk_voiture
metrics["peak_hours_moto"] = sorted(range(24), key=lambda h: hourly_risk_moto[h], reverse=True)[:5]
metrics["peak_hours_voiture"] = sorted(range(24), key=lambda h: hourly_risk_voiture[h], reverse=True)[:5]
metrics["top_montreal_clusters"] = mtl_clusters
metrics["top_toronto_clusters"] = tor_clusters

with open(os.path.join(OUT_DIR, "colab_traffic_metrics.json"), "w", encoding="utf-8") as f:
    json.dump(metrics, f, ensure_ascii=False, indent=2)
with open(os.path.join(OUT_DIR, "colab_prevention_pack_draft.json"), "w", encoding="utf-8") as f:
    json.dump(draft, f, ensure_ascii=False, indent=2)

summary_lines = [
    "# Viim Colab Road-Safety & Collision Analysis Report (Finalized)",
    f"- Montreal SPVM ({len(mtl_v):,} geocoded): Moto severe/fatal = {metrics['datasets']['montreal_spvm']['moto_severe_or_fatal_rate']:.2%} vs Car-only = {metrics['datasets']['montreal_spvm']['car_severe_or_fatal_rate']:.2%} ({metrics['datasets']['montreal_spvm']['moto_to_car_severity_ratio']}x)",
    f"- SAAQ Quebec ({len(saaq):,} provincial crashes, {saaq_qc_rows:,} Capitale-Nationale): Moto severe/fatal = {saaq_moto_sev:.2%} vs Car = {saaq_car_sev:.2%} ({round(saaq_moto_sev / saaq_car_sev, 2)}x) | Moto fatal = {saaq_moto_fat:.2%} vs Car = {saaq_car_fat:.2%} ({metrics['datasets']['quebec_saaq']['moto_to_car_fatality_ratio']}x)",
    f"- Toronto KSI ({len(tor_agg):,} unique KSI events): Moto fatal = {metrics['datasets']['toronto_ksi']['moto_fatal_rate_within_ksi']:.2%}, Aggressive = {metrics['datasets']['toronto_ksi']['aggressive_driving_share_ksi']:.1%}, Red-light = {metrics['datasets']['toronto_ksi']['red_light_share_ksi']:.1%}, Dark/twilight = {metrics['datasets']['toronto_ksi']['dark_or_twilight_share_ksi']:.1%}",
    f"- Peak hours Moto: {metrics['peak_hours_moto']} | Peak hours Voiture: {metrics['peak_hours_voiture']}",
    "- Top Montreal DBSCAN clusters:",
] + [f"  - {c['street_label']} ({c['lat']}, {c['lon']}) n={c['total_collisions']} moto={c['moto_collisions']}" for c in mtl_clusters[:5]] + [
    "- Top Toronto DBSCAN clusters:"
] + [f"  - {c['street_label']} ({c['lat']}, {c['lon']}) n={c['total_collisions']} moto={c['moto_collisions']}" for c in tor_clusters[:5]]

with open(os.path.join(OUT_DIR, "colab_prevention_report.md"), "w", encoding="utf-8") as f:
    f.write("\n".join(summary_lines))

print("\n".join(summary_lines))
