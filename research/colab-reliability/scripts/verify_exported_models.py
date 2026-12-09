#!/usr/bin/env python3
"""
Pure-Python (zero ML dependency) verification of exported Viim V-Next artifacts.
Proves that the pure JSON trees and parameters in results/viim_vnext_artifacts.json
reproduce Colab LightGBM probabilities to < 1e-6 without scikit-learn or lightgbm.
"""

import json
import math
from pathlib import Path

ARTIFACTS_PATH = Path(
    "/Users/lookasbrook/05_Dev/apps/Viim-ios/research/colab-reliability/results/viim_vnext_artifacts.json"
)


def eval_tree(node: dict, features: list[float]) -> float:
    while "v" not in node:
        node = node["l"] if features[node["f"]] <= node["t"] else node["r"]
    return float(node["v"])


def eval_binary_gbdt(model: dict, features: list[float]) -> float:
    margin = sum(eval_tree(tree, features) for tree in model["trees"])
    return 1.0 / (1.0 + math.exp(-max(-30.0, min(30.0, margin))))


def eval_multiclass_gbdt(model: dict, features: list[float]) -> list[float]:
    logits = []
    for class_trees in model["trees_by_class"]:
        logits.append(sum(eval_tree(tree, features) for tree in class_trees))
    m = max(logits)
    exps = [math.exp(v - m) for v in logits]
    tot = sum(exps)
    return [e / tot for e in exps]


def main() -> None:
    with ARTIFACTS_PATH.open("r", encoding="utf-8") as f:
        art = json.load(f)

    max_err_global = 0.0

    # 1. Verify Car & Moto collision GBDTs
    for key in ("car_collision_model", "moto_collision_model"):
        model = art[key]
        vecs = model["verification_vectors"]
        assert len(vecs) >= 10, f"Expected >= 10 verification vectors for {key}"
        max_err = 0.0
        for vec in vecs:
            prob = eval_binary_gbdt(model, vec["features"])
            err = abs(prob - vec["expected_prob"])
            max_err = max(max_err, err)
        max_err_global = max(max_err_global, max_err)
        print(f"[PASS] {key}: {len(vecs)} vectors verified | max_abs_diff = {max_err:.3e}")
        assert max_err < 1e-6, f"Parity check failed for {key}: {max_err}"

    # 2. Verify Vehicle Mode multiclass GBDT
    vm_model = art["vehicle_mode_model"]
    vecs = vm_model["verification_vectors"]
    max_err_vm = 0.0
    for vec in vecs:
        probs = eval_multiclass_gbdt(vm_model, vec["features"])
        for p, exp_p in zip(probs, vec["expected_probs"]):
            max_err_vm = max(max_err_vm, abs(p - exp_p))
    max_err_global = max(max_err_global, max_err_vm)
    print(f"[PASS] vehicle_mode_model: {len(vecs)} vectors verified | max_abs_diff = {max_err_vm:.3e}")
    assert max_err_vm < 1e-6, f"Parity check failed for vehicle_mode_model: {max_err_vm}"

    # 3. Sanity-check Kalman & VSP fuel parameters
    for vt in ("moto", "voiture", "velo"):
        assert vt in art["kalman_and_dynamics_params"], f"Missing params for {vt}"
    for vt in ("moto", "voiture"):
        anchors = art["vsp_fuel_anchors"][vt]
        assert len(anchors) >= 5
    print(f"[PASS] All exported artifacts verified cleanly (global max_abs_diff = {max_err_global:.3e}).")


if __name__ == "__main__":
    main()
