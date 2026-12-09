#!/usr/bin/env python3
"""Consolidate Colab experiment results & models into final downloadable bundle."""

import json
import tarfile

with open("/content/exp1_results.json", "r", encoding="utf-8") as f:
    exp1 = json.load(f)
with open("/content/exp2_results.json", "r", encoding="utf-8") as f:
    exp2_res = json.load(f)
with open("/content/exp2_models.json", "r", encoding="utf-8") as f:
    exp2_mod = json.load(f)
with open("/content/exp3_results.json", "r", encoding="utf-8") as f:
    exp3_res = json.load(f)
with open("/content/exp3_model.json", "r", encoding="utf-8") as f:
    exp3_mod = json.load(f)

artifacts = {
    "schema_version": "viim-vnext-2026-colab-v1",
    "kalman_and_dynamics_params": exp1["best_params_by_vehicle"],
    "vsp_fuel_anchors": {
        "moto": exp1["vsp_fuel_curves"]["moto_anchors"],
        "voiture": exp1["vsp_fuel_curves"]["car_anchors"],
        "baseline_v12": exp1["vsp_fuel_curves"]["baseline_anchors"],
        "calibrated_relative_modulation_clamp": [0.75, 1.35],
    },
    "car_collision_model": exp2_mod["car_collision_model"],
    "moto_collision_model": exp2_mod["moto_collision_model"],
    "vehicle_mode_model": exp3_mod,
}

summary = {
    "exp1_gps_dynamics_fuel": {
        "best_params_by_vehicle": exp1["best_params_by_vehicle"],
        "synthetic_holdout_eval": exp1["synthetic_holdout_eval"],
        "real_trips_comparison": exp1["real_trips_comparison"],
        "vsp_fuel_curves": exp1["vsp_fuel_curves"],
    },
    "exp2_collision_detection": exp2_res,
    "exp3_vehicle_mode": exp3_res,
}

with open("/content/viim_vnext_artifacts.json", "w", encoding="utf-8") as f:
    json.dump(artifacts, f, indent=2)
with open("/content/all_metrics_summary.json", "w", encoding="utf-8") as f:
    json.dump(summary, f, indent=2)

with tarfile.open("/content/viim_colab_bundle.tar.gz", "w:gz") as tar:
    tar.add("/content/viim_vnext_artifacts.json", arcname="results/viim_vnext_artifacts.json")
    tar.add("/content/all_metrics_summary.json", arcname="results/all_metrics_summary.json")
    tar.add("/content/plots/exp1_kalman_and_vsp_fuel.png", arcname="plots/exp1_kalman_and_vsp_fuel.png")
    tar.add("/content/plots/exp1_benchmark_metrics.png", arcname="plots/exp1_benchmark_metrics.png")
    tar.add("/content/plots/exp2_collision_roc_and_moto.png", arcname="plots/exp2_collision_roc_and_moto.png")
    tar.add("/content/plots/exp3_vehicle_mode_confusion.png", arcname="plots/exp3_vehicle_mode_confusion.png")

print("Bundled /content/viim_colab_bundle.tar.gz successfully.")
