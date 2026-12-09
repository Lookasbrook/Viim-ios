#!/usr/bin/env python3
"""
Experiment 3 (Colab): Vehicle Mode Consistency Classifier
Distinguishes 4 modes (moto, voiture, velo, pieton) from 60s IMU (50Hz) + GPS (1Hz)
to detect declared-profile mismatches (e.g., profile=moto while driving car or walking).
Exports compact pure-JSON multi-class LightGBM trees.
"""

import json
import math
import os

import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt
import numpy as np
from sklearn.metrics import classification_report, confusion_matrix, f1_score
import lightgbm as lgb

os.makedirs("/content/plots", exist_ok=True)

CLASSES = ["moto", "voiture", "velo", "pieton"]
FS = 50
WIN_S = 60
N_FRAMES = FS * WIN_S  # 3000 samples

FEATURE_NAMES = [
    "speed_mean_kmh",
    "speed_p90_kmh",
    "speed_std_kmh",
    "moving_ratio",
    "acc_rms_total",
    "acc_band_1_3hz_ratio",
    "acc_band_3_8hz_ratio",
    "acc_band_8_22hz_ratio",
    "hf_to_lf_ratio",
    "gyro_rms",
    "tilt_std_deg",
    "turn_lean_correlation",
    "jerk_rms",
    "vert_zero_crossing_hz",
]


def simulate_60s_mode(mode: str, rng: np.random.Generator) -> np.ndarray:
    t = np.arange(N_FRAMES) / FS
    placement = rng.choice(["mount", "pocket", "backpack"], p=[0.4, 0.4, 0.2])
    road = rng.choice(["asphalt", "urban_rough", "laterite"], p=[0.35, 0.40, 0.25])

    # Speed trajectory (km/h)
    if mode == "pieton":
        base_spd = float(rng.uniform(2.5, 7.5))
        spd_true = np.clip(base_spd + 1.2 * np.sin(2 * math.pi * 0.05 * t) + rng.normal(0, 0.6, N_FRAMES), 0.0, 12.0)
        cadence_hz = float(rng.uniform(1.6, 2.5))
        cadence_amp = float(rng.uniform(0.28, 0.65)) if placement != "mount" else float(rng.uniform(0.15, 0.35))
        vib_3_8 = 0.03
        vib_8_22 = 0.02
        lean_sign = 0.0
        tilt_jit = float(rng.uniform(4.0, 14.0))
    elif mode == "velo":
        base_spd = float(rng.uniform(10.0, 29.0))
        spd_true = np.clip(base_spd + 4.5 * np.sin(2 * math.pi * 0.03 * t + rng.random() * 6), 0.0, 42.0)
        cadence_hz = float(rng.uniform(1.0, 1.65))
        cadence_amp = float(rng.uniform(0.10, 0.30)) if placement == "pocket" else float(rng.uniform(0.03, 0.10))
        vib_3_8 = {"asphalt": 0.06, "urban_rough": 0.15, "laterite": 0.28}[road]
        vib_8_22 = {"asphalt": 0.05, "urban_rough": 0.12, "laterite": 0.22}[road]
        lean_sign = 0.65 if placement != "pocket" else 0.35
        tilt_jit = float(rng.uniform(3.5, 11.0))
    elif mode == "moto":
        # 30% urban congestion overlap with velo speeds (12-28 km/h)
        base_spd = float(rng.uniform(12.0, 28.0)) if rng.random() < 0.30 else float(rng.uniform(25.0, 82.0))
        spd_true = np.clip(base_spd + rng.uniform(5.0, 18.0) * np.sin(2 * math.pi * 0.04 * t + rng.random() * 6), 0.0, 115.0)
        cadence_hz = 1.2
        cadence_amp = 0.02
        vib_3_8 = {"asphalt": 0.08, "urban_rough": 0.18, "laterite": 0.30}[road]
        vib_8_22 = {"asphalt": 0.14, "urban_rough": 0.25, "laterite": 0.40}[road]
        lean_sign = 1.0 if placement != "pocket" else float(rng.uniform(0.35, 0.85))
        tilt_jit = float(rng.uniform(3.0, 10.0))
    else:  # voiture
        # 25% slow urban congestion overlap (12-28 km/h)
        base_spd = float(rng.uniform(12.0, 28.0)) if rng.random() < 0.25 else float(rng.uniform(25.0, 98.0))
        spd_true = np.clip(base_spd + rng.uniform(6.0, 22.0) * np.sin(2 * math.pi * 0.03 * t + rng.random() * 6), 0.0, 130.0)
        cadence_hz = 1.0
        cadence_amp = 0.01
        vib_3_8 = {"asphalt": 0.05, "urban_rough": 0.14, "laterite": 0.26}[road]
        vib_8_22 = {"asphalt": 0.03, "urban_rough": 0.09, "laterite": 0.20}[road]
        lean_sign = -0.15 if placement != "pocket" else float(rng.uniform(-0.2, 0.35))
        tilt_jit = float(rng.uniform(1.0, 5.5))

    # Turns & lateral acceleration
    yaw_rate = 0.22 * np.sin(2 * math.pi * 0.08 * t + rng.random() * 6) + rng.normal(0, 0.03, N_FRAMES)
    a_lat = (spd_true / 3.6) * yaw_rate / 9.81
    roll_deg = lean_sign * np.degrees(np.arctan(np.clip(a_lat, -0.8, 0.8))) + rng.normal(0, tilt_jit * 0.15, N_FRAMES)

    # Vertical signal: cadence + 3-8Hz + 8-22Hz
    f_mid = float(rng.uniform(4.0, 7.0))
    f_hf = float(rng.uniform(11.0, 19.0))
    a_vert = (
        cadence_amp * np.sin(2 * math.pi * cadence_hz * t)
        + vib_3_8 * np.sin(2 * math.pi * f_mid * t)
        + vib_8_22 * np.sin(2 * math.pi * f_hf * t)
        + rng.normal(0, 0.04 + 0.3 * vib_8_22, N_FRAMES)
    )
    a_lon = np.gradient(spd_true / 3.6, 1.0 / FS) / 9.81 + rng.normal(0, 0.03 + 0.2 * vib_3_8, N_FRAMES)
    a_tot = np.sqrt(a_vert**2 + a_lat**2 + a_lon**2)
    gyro_mag = np.sqrt(yaw_rate**2 + (np.gradient(np.radians(roll_deg), 1.0 / FS)) ** 2) + rng.normal(0, 0.05, N_FRAMES)
    gyro_mag = np.maximum(0.0, gyro_mag)

    # 1 Hz GPS speed samples (60 points)
    gps_spds = np.maximum(0.0, spd_true[::FS] + rng.normal(0, 1.4, WIN_S))
    spd_mean = float(np.mean(gps_spds))
    spd_p90 = float(np.percentile(gps_spds, 90))
    spd_std = float(np.std(gps_spds))
    moving_ratio = float(np.mean(gps_spds > 4.0))

    # Spectral power in bands using FFT on detrended vertical signal
    sig = a_vert - np.mean(a_vert)
    freqs = np.fft.rfftfreq(N_FRAMES, d=1.0 / FS)
    psd = np.abs(np.fft.rfft(sig)) ** 2
    tot_pow = float(np.sum(psd[(freqs >= 0.5) & (freqs <= 24.0)])) + 1e-9
    p_1_3 = float(np.sum(psd[(freqs >= 1.0) & (freqs < 3.0)])) / tot_pow
    p_3_8 = float(np.sum(psd[(freqs >= 3.0) & (freqs < 8.0)])) / tot_pow
    p_8_22 = float(np.sum(psd[(freqs >= 8.0) & (freqs <= 22.0)])) / tot_pow
    hf_lf = (p_8_22 + 1e-4) / (p_1_3 + p_3_8 + 1e-4)

    # Turn-lean correlation: sign & strength of cov(roll_deg, a_lat)
    if np.std(a_lat) > 0.01 and np.std(roll_deg) > 0.1:
        turn_lean_corr = float(np.corrcoef(roll_deg, a_lat)[0, 1])
    else:
        turn_lean_corr = 0.0

    jerk_rms = float(np.sqrt(np.mean((np.diff(a_tot) * FS) ** 2)))
    # Zero crossing rate of detrended vertical acceleration (Hz)
    zcr = float(np.sum(sig[:-1] * sig[1:] < 0) / (2.0 * WIN_S))

    return np.array([
        spd_mean,
        spd_p90,
        spd_std,
        moving_ratio,
        float(np.sqrt(np.mean(a_tot**2))),
        p_1_3,
        p_3_8,
        p_8_22,
        hf_lf,
        float(np.sqrt(np.mean(gyro_mag**2))),
        float(np.std(roll_deg)),
        turn_lean_corr,
        jerk_rms,
        zcr,
    ], dtype=np.float64)


def lgbm_tree_to_json(node: dict) -> dict:
    if "leaf_value" in node:
        return {"v": float(node["leaf_value"])}
    return {
        "f": int(node["split_feature"]),
        "t": float(node["threshold"]),
        "l": lgbm_tree_to_json(node["left_child"]),
        "r": lgbm_tree_to_json(node["right_child"]),
    }


def eval_json_multiclass(trees_by_class: list[list[dict]], X: np.ndarray) -> np.ndarray:
    n_classes = len(trees_by_class)
    probs = np.zeros((len(X), n_classes), dtype=np.float64)
    for i in range(len(X)):
        row = X[i]
        logits = []
        for c in range(n_classes):
            s = 0.0
            for tr in trees_by_class[c]:
                node = tr
                while "v" not in node:
                    node = node["l"] if row[node["f"]] <= node["t"] else node["r"]
                s += node["v"]
            logits.append(s)
        m = max(logits)
        exps = [math.exp(v - m) for v in logits]
        tot = sum(exps)
        probs[i] = [e / tot for e in exps]
    return probs


def main() -> None:
    rng = np.random.default_rng(4026)
    X_list, y_list = [], []
    for c_idx, mode in enumerate(CLASSES):
        for _ in range(1200):
            X_list.append(simulate_60s_mode(mode, rng))
            y_list.append(c_idx)
    X = np.vstack(X_list)
    y = np.array(y_list)

    perm = rng.permutation(len(y))
    X, y = X[perm], y[perm]
    split = int(0.75 * len(y))
    X_tr, y_tr = X[:split], y[:split]
    X_te, y_te = X[split:], y[split:]

    clf = lgb.LGBMClassifier(
        objective="multiclass",
        num_class=len(CLASSES),
        n_estimators=20,  # 20 rounds * 4 classes = 80 tiny trees
        max_depth=4,
        num_leaves=10,
        learning_rate=0.12,
        min_child_samples=30,
        random_state=4026,
        verbose=-1,
    )
    clf.fit(X_tr, y_tr)
    probs = clf.predict_proba(X_te)
    preds = np.argmax(probs, axis=1)
    macro_f1 = float(f1_score(y_te, preds, average="macro"))
    cm = confusion_matrix(y_te, preds)
    report = classification_report(y_te, preds, target_names=CLASSES, output_dict=True)

    # High-confidence mismatch detection (>=0.85)
    max_p = np.max(probs, axis=1)
    hc_mask = max_p >= 0.85
    hc_acc = float(np.mean(preds[hc_mask] == y_te[hc_mask]))
    hc_cov = float(np.mean(hc_mask))

    # Export per-class JSON trees
    dump = clf.booster_.dump_model()
    n_classes = len(CLASSES)
    trees_by_class = [[] for _ in range(n_classes)]
    for t_idx, t_info in enumerate(dump["tree_info"]):
        trees_by_class[t_idx % n_classes].append(lgbm_tree_to_json(t_info["tree_structure"]))

    json_probs = eval_json_multiclass(trees_by_class, X_te)
    max_diff = float(np.max(np.abs(json_probs - probs)))
    assert max_diff < 1e-4, f"Multiclass JSON mismatch: {max_diff}"

    print(f"Vehicle Mode Macro-F1={macro_f1:.4f} | High-Conf (>=0.85) Acc={hc_acc:.4f} (Cov={hc_cov:.3f}) | JSON parity diff={max_diff:.2e}")
    print("Confusion matrix:\n", cm)

    # Plot Confusion Matrix
    fig, ax = plt.subplots(figsize=(6.2, 5.2))
    im = ax.imshow(cm, cmap="Blues")
    ax.set_xticks(range(len(CLASSES)))
    ax.set_yticks(range(len(CLASSES)))
    ax.set_xticklabels(["Moto", "Voiture", "Vélo", "Piéton"])
    ax.set_yticklabels(["Moto", "Voiture", "Vélo", "Piéton"])
    ax.set_xlabel("Mode prédit")
    ax.set_ylabel("Mode réel")
    ax.set_title(f"Cohérence Mode Véhicule (Macro-F1={macro_f1:.3f})")
    for i in range(len(CLASSES)):
        for j in range(len(CLASSES)):
            ax.text(j, i, str(cm[i, j]), ha="center", va="center",
                    color="white" if cm[i, j] > cm.max() / 2 else "black")
    plt.colorbar(im, ax=ax)
    plt.tight_layout()
    plt.savefig("/content/plots/exp3_vehicle_mode_confusion.png", dpi=150)
    plt.close()

    with open("/content/exp3_results.json", "w", encoding="utf-8") as f:
        json.dump({
            "macro_f1": round(macro_f1, 4),
            "high_conf_threshold": 0.85,
            "high_conf_accuracy": round(hc_acc, 4),
            "high_conf_coverage": round(hc_cov, 4),
            "confusion_matrix": cm.tolist(),
            "classification_report": report,
        }, f, indent=2)

    with open("/content/exp3_model.json", "w", encoding="utf-8") as f:
        json.dump({
            "classes": CLASSES,
            "feature_names": FEATURE_NAMES,
            "high_conf_threshold": 0.85,
            "trees_by_class": trees_by_class,
            "verification_vectors": [
                {"features": [float(v) for v in X_te[i]], "expected_probs": [float(p) for p in probs[i]]}
                for i in range(12)
            ],
        }, f, indent=2)
    print("Saved /content/exp3_results.json, /content/exp3_model.json, and plot.")


if __name__ == "__main__":
    main()
