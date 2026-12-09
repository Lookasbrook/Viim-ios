#!/usr/bin/env python3
"""Resolve distinct real street/interchange coordinates in Ouagadougou & Quebec City
using Photon (Komoot OSM search) + Nominatim, strictly rejecting city/province centroids."""
import json
import time
import requests

HEADERS = {"User-Agent": "ViimRoadSafetyResearch/1.0"}

# Reject bounding centroids: Ouaga city node (12.368187, -1.527094) and Quebec province center (52.476089, -71.825867)
REJECT_COORDS = [
    (12.368187, -1.527094),
    (52.476089, -71.825867),
    (46.813878, -71.207981), # generic Quebec City centroid
]

def too_close_to_centroid(lat, lon):
    for rlat, rlon in REJECT_COORDS:
        if abs(lat - rlat) < 0.0015 and abs(lon - rlon) < 0.0015:
            return True
    return False

def search_osm(queries, lat_bias, lon_bias, lat_range, lon_range):
    # Try Nominatim with strict street/structured queries first, then Photon Komoot
    for q in queries:
        try:
            r = requests.get(
                "https://nominatim.openstreetmap.org/search",
                params={"q": q, "format": "json", "limit": 5},
                headers=HEADERS,
                timeout=15,
            )
            time.sleep(1.1)
            if r.status_code == 200:
                for item in r.json():
                    lat, lon = float(item["lat"]), float(item["lon"])
                    cls = item.get("class", "")
                    typ = item.get("type", "")
                    if not (lat_range[0] <= lat <= lat_range[1] and lon_range[0] <= lon <= lon_range[1]):
                        continue
                    if typ in {"city", "administrative", "state", "country"}:
                        continue
                    if too_close_to_centroid(lat, lon):
                        continue
                    return round(lat, 6), round(lon, 6), f"nominatim:{cls}/{typ} ({item.get('display_name','')[:55]})"
        except Exception:
            pass

        try:
            r = requests.get(
                "https://photon.komoot.io/api/",
                params={"q": q, "lat": lat_bias, "lon": lon_bias, "limit": 5},
                headers=HEADERS,
                timeout=15,
            )
            time.sleep(0.4)
            if r.status_code == 200:
                for feat in r.json().get("features", []):
                    coords = feat.get("geometry", {}).get("coordinates", [])
                    props = feat.get("properties", {})
                    if len(coords) != 2:
                        continue
                    lon, lat = float(coords[0]), float(coords[1])
                    if not (lat_range[0] <= lat <= lat_range[1] and lon_range[0] <= lon <= lon_range[1]):
                        continue
                    if props.get("osm_value") in {"city", "administrative", "state", "country"}:
                        continue
                    if too_close_to_centroid(lat, lon):
                        continue
                    return round(lat, 6), round(lon, 6), f"photon:{props.get('osm_key')}/{props.get('osm_value')} ({props.get('name','')})"
        except Exception:
            pass
    return None

TARGETS = {
    "bf_ouaga_jeunesse": (["Boulevard de la Jeunesse, Ouagadougou", "Avenue de la Jeunesse, Ouagadougou"], 12.35, -1.53, (12.28, 12.44), (-1.62, -1.44)),
    "bf_ouaga_insurrection": (["Boulevard de l'Insurrection Populaire, Ouagadougou", "Boulevard Charles de Gaulle, Ouagadougou", "Avenue Charles de Gaulle, Ouagadougou"], 12.37, -1.50, (12.28, 12.44), (-1.62, -1.44)),
    "bf_ouaga_bassawarga": (["Avenue Bassawarga, Ouagadougou", "Bassawarga, Ouagadougou"], 12.36, -1.53, (12.28, 12.44), (-1.62, -1.44)),
    "bf_ouaga_echangeur_ouest": (["Echangeur de l'Ouest, Ouagadougou", "N1 Gounghin, Ouagadougou"], 12.356, -1.576, (12.28, 12.44), (-1.62, -1.44)),
    "bf_ouaga_patte_doie": (["Echangeur de la Patte d'Oie, Ouagadougou", "Patte d'Oie, Ouagadougou", "Rond point Patte d'Oie, Ouagadougou"], 12.337, -1.520, (12.28, 12.44), (-1.62, -1.44)),
    "bf_ouaga_nations_unies": (["Rond-point des Nations Unies, Ouagadougou", "Place des Nations Unies, Ouagadougou"], 12.369, -1.519, (12.28, 12.44), (-1.62, -1.44)),
    "bf_ouaga_kwame_nkrumah": (["Avenue Kwame Nkrumah, Ouagadougou", "Kwame Nkrumah, Ouagadougou"], 12.361, -1.523, (12.28, 12.44), (-1.62, -1.44)),
    "bf_ouaga_echangeur_est": (["Echangeur de l'Est, Ouagadougou", "Kossodo RN4, Ouagadougou"], 12.371, -1.455, (12.28, 12.44), (-1.62, -1.44)),
    "bf_ouaga_echangeur_nord": (["Echangeur du Nord, Ouagadougou", "Tampouy RN2, Ouagadougou"], 12.408, -1.542, (12.28, 12.46), (-1.62, -1.44)),
    "bf_ouaga_tansoba": (["Boulevard Tansoba, Ouagadougou", "Boulevard des Tensoba, Ouagadougou", "Avenue des Tensoba, Ouagadougou"], 12.353, -1.475, (12.28, 12.44), (-1.62, -1.44)),
    "bf_bobo_entree_est": (["RN1 Secteur 25 Bobo-Dioulasso", "Avenue de la Revolution, Bobo-Dioulasso", "N1, Bobo-Dioulasso"], 11.186, -4.253, (11.12, 11.24), (-4.36, -4.20)),
    "ca_qc_felix_henri4": (["Autoroute Henri-IV, Quebec", "Autoroute Felix-Leclerc, Quebec"], 46.798, -71.318, (46.70, 46.92), (-71.45, -71.12)),
    "ca_qc_hamel_laurentienne": (["Boulevard Wilfrid-Hamel, Quebec", "Autoroute Laurentienne, Quebec"], 46.826, -71.246, (46.70, 46.92), (-71.45, -71.12)),
    "ca_qc_laurier_eglise": (["Boulevard Laurier, Quebec", "Route de l'Eglise, Quebec"], 46.770, -71.288, (46.70, 46.92), (-71.45, -71.12)),
}

draft_path = "/Users/lookasbrook/05_Dev/apps/Viim-ios/research/colab-prevention/results/colab_prevention_pack_draft.json"
with open(draft_path, "r", encoding="utf-8") as f:
    draft = json.load(f)

for z in draft["zones"]:
    zid = z["id"]
    if zid in TARGETS:
        queries, lb_lat, lb_lon, lr, lonr = TARGETS[zid]
        res = search_osm(queries, lb_lat, lb_lon, lr, lonr)
        if res:
            z["latitude"], z["longitude"], z["osm_resolution"] = res
            print(f"OK {zid}: ({z['latitude']}, {z['longitude']}) via {z['osm_resolution']}")
        else:
            print(f"MISS {zid}: kept ({z['latitude']}, {z['longitude']})")

with open(draft_path, "w", encoding="utf-8") as f:
    json.dump(draft, f, ensure_ascii=False, indent=2)
