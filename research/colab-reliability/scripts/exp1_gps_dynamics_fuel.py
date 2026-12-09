#!/usr/bin/env python3
"""
Experiment 1 (Colab): GPS Filtering, Distance, Max Speed, Driving Dynamics,
Elevation, Quality & VSP Fuel Modeling across Moto, Voiture, and Velo.
"""

import json
import math
import os
from pathlib import Path

import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt
import numpy as np

os.makedirs("/content/plots", exist_ok=True)
RNG = np.random.default_rng(42)

# ---------------------------------------------------------------------------
# 1. Vehicle physical specs & Viim baseline constants
# ---------------------------------------------------------------------------
MAX_REASONABLE_SPEED_KMH = {"moto": 160.0, "voiture": 220.0, "velo": 70.0}

BASELINE_SPEED_FUEL_ANCHORS = [
    (15.0, 1.20),
    (27.5, 1.12),
    (45.0, 1.05),
    (72.5, 1.00),
    (100.0, 1.05),
    (120.0, 1.12),
]


def baseline_speed_fuel_factor(speed_kmh: float) -> float:
    anchors = BASELINE_SPEED_FUEL_ANCHORS
    if not math.isfinite(speed_kmh):
        return 1.0
    if speed_kmh <= anchors[0][0]:
        return anchors[0][1]
    if speed_kmh >= anchors[-1][0]:
        return anchors[-1][1]
    for (s0, f0), (s1, f1) in zip(anchors[:-1], anchors[1:]):
        if speed_kmh <= s1:
            return f0 + (speed_kmh - s0) / (s1 - s0) * (f1 - f0)
    return 1.0


# ---------------------------------------------------------------------------
# 2. Exact Baseline Viim Replicas (Swift/Kotlin parity)
# ---------------------------------------------------------------------------
def baseline_trip_metrics(points: list[dict], vehicle_type: str) -> dict:
    max_reasonable = MAX_REASONABLE_SPEED_KMH[vehicle_type]
    valid = [
        p for p in points
        if 0.0 <= p["h_acc"] <= 100.0 and math.isfinite(p["x_m"]) and math.isfinite(p["y_m"])
    ]
    valid.sort(key=lambda p: p["t_rel"])
    if len(valid) < 2:
        return {"distance_m": 0.0, "max_speed_kmh": None, "valid_seg": 0, "rej_seg": 0}

    def has_reliable_mv_speed(p: dict) -> bool:
        return (
            math.isfinite(p["speed_kmh"])
            and p["speed_kmh"] > 3.0
            and 0.0 <= p["h_acc"] <= 50.0
            and 0.0 <= p["s_acc"] <= 3.0
        )

    total_dist = 0.0
    valid_seg = 0
    rej_seg = 0
    anchor = valid[0]
    for cur in valid[1:]:
        dt_gps = cur["t_rel"] - anchor["t_rel"]
        dt_rec = (
            (cur["received_t_rel"] - anchor["received_t_rel"])
            if cur.get("received_t_rel") is not None and anchor.get("received_t_rel") is not None
            else dt_gps
        )
        elapsed = max(dt_gps, dt_rec)
        if elapsed <= 0.0:
            rej_seg += 1
            continue
        dist = math.hypot(cur["x_m"] - anchor["x_m"], cur["y_m"] - anchor["y_m"])
        seg_speed = dist / elapsed * 3.6
        if not math.isfinite(seg_speed) or seg_speed > max_reasonable:
            rej_seg += 1
            continue
        mv_speed = has_reliable_mv_speed(anchor) or has_reliable_mv_speed(cur)
        unc = max(0.0, anchor["h_acc"]) + max(0.0, cur["h_acc"])
        if not mv_speed and dist <= unc:
            seg_dist = 0.0
        else:
            seg_dist = max(0.0, dist)
        total_dist += seg_dist
        valid_seg += 1
        if seg_dist > 0.0:
            anchor = cur

    # Max speed
    acc_speeds = [
        p["speed_kmh"]
        for p in points
        if 0.0 <= p["h_acc"] <= 50.0
        and 0.0 <= p["s_acc"] <= 3.0
        and math.isfinite(p["speed_kmh"])
        and 0.0 <= p["speed_kmh"] <= max_reasonable
    ]
    if not acc_speeds:
        # Fallback for stored polylines where speedAccuracy wasn't persisted (-1)
        acc_speeds_stored = [
            p["speed_kmh"]
            for p in points
            if 0.0 <= p["h_acc"] <= 50.0
            and math.isfinite(p["speed_kmh"])
            and 0.0 <= p["speed_kmh"] <= max_reasonable
        ]
        max_spd = max(acc_speeds_stored) if acc_speeds_stored else None
    else:
        max_spd = max(acc_speeds)

    return {
        "distance_m": total_dist,
        "max_speed_kmh": max_spd,
        "valid_seg": valid_seg,
        "rej_seg": rej_seg,
    }


def baseline_driving_dynamics(points: list[dict], vehicle_type: str, distance_km: float, allow_unknown_sacc: bool = False) -> dict | None:
    max_reasonable = MAX_REASONABLE_SPEED_KMH[vehicle_type]
    pts = [
        p for p in points
        if 0.0 <= p["h_acc"] <= 50.0
        and ((0.0 <= p["s_acc"] <= 3.0) or (allow_unknown_sacc and p["s_acc"] < 0.0))
        and math.isfinite(p["speed_kmh"])
        and 0.0 <= p["speed_kmh"] <= max_reasonable
    ]
    pts.sort(key=lambda p: p["t_rel"])
    if len(pts) < 2:
        return None

    analyzed = 0.0
    idle = 0.0
    mv_sum = 0.0
    mv_dur = 0.0
    hard_acc = 0
    hard_brk = 0
    pos_acc_sq = 0.0
    pos_acc_dur = 0.0
    acc_active = False
    brk_active = False

    for prev, cur in zip(pts[:-1], pts[1:]):
        dt = cur["t_rel"] - prev["t_rel"]
        if dt < 0.4 or dt > 8.0:
            acc_active = False
            brk_active = False
            continue
        analyzed += dt
        avg_spd = (prev["speed_kmh"] + cur["speed_kmh"]) / 2.0
        if avg_spd < 4.0:
            idle += dt
        else:
            mv_sum += avg_spd * dt
            mv_dur += dt
        a_ms2 = (cur["speed_kmh"] - prev["speed_kmh"]) / 3.6 / dt
        if a_ms2 >= 2.5:
            if not acc_active:
                hard_acc += 1
            acc_active = True
            brk_active = False
        elif a_ms2 <= -3.0:
            if not brk_active:
                hard_brk += 1
            brk_active = True
            acc_active = False
        else:
            if a_ms2 < 1.0:
                acc_active = False
            if a_ms2 > -1.0:
                brk_active = False
        if a_ms2 > 0.0:
            pos_acc_sq += a_ms2 * a_ms2 * dt
            pos_acc_dur += dt

    if analyzed < 60.0:
        return None
    mean_mv = mv_sum / mv_dur if mv_dur > 0 else 0.0
    idle_ratio = idle / analyzed
    rms = math.sqrt(pos_acc_sq / pos_acc_dur) if pos_acc_dur > 0 else 0.0
    return {
        "mean_moving_speed_kmh": mean_mv,
        "idle_ratio": idle_ratio,
        "hard_acc": hard_acc,
        "hard_brk": hard_brk,
        "acc_rms": rms,
        "analyzed_sec": analyzed,
        "distance_km": distance_km,
    }


def baseline_elevation(points: list[dict], ref_dist_km: float) -> dict | None:
    if ref_dist_km <= 0:
        return None
    pts = [
        p for p in points
        if p.get("alt_m") is not None
        and math.isfinite(p["alt_m"])
        and 0.0 <= p["h_acc"] <= 100.0
        and 0.0 <= p["v_acc"] <= 20.0
    ]
    pts.sort(key=lambda p: p["t_rel"])
    if len(pts) < 2:
        return None
    win_start = pts[0]
    prev = pts[0]
    win_dist = 0.0
    analyzed_dist = 0.0
    gain = 0.0
    loss = 0.0
    for cur in pts[1:]:
        seg_d = math.hypot(cur["x_m"] - prev["x_m"], cur["y_m"] - prev["y_m"])
        prev = cur
        if not math.isfinite(seg_d) or seg_d <= 0.0 or seg_d > 500.0:
            win_start = cur
            win_dist = 0.0
            continue
        win_dist += seg_d
        if win_dist < 150.0:
            continue
        alt_d = cur["alt_m"] - win_start["alt_m"]
        grade = alt_d / win_dist
        if not math.isfinite(grade) or abs(grade) > 0.25:
            win_start = cur
            win_dist = 0.0
            continue
        unc = max(win_start["v_acc"], cur["v_acc"])
        cons = max(0.0, abs(alt_d) - unc)
        if alt_d > 0:
            gain += cons
        elif alt_d < 0:
            loss += cons
        analyzed_dist += win_dist
        win_start = cur
        win_dist = 0.0
    cov = min(1.0, analyzed_dist / (ref_dist_km * 1000.0))
    if analyzed_dist < 300.0 or cov < 0.5:
        return None
    return {"gain_m": gain, "loss_m": loss, "coverage": cov}


# ---------------------------------------------------------------------------
# 3. V-Next Algorithms: 2D Kalman + Mahalanobis, 1D Speed Kalman, Dynamics, Elev
# ---------------------------------------------------------------------------
def _rts_2x2_backward(steps: list[tuple]) -> list[tuple[float, float, float, float]]:
    """
    Closed-form 2x2 Rauch-Tung-Striebel backward smoother for [state, deriv].
    Each item in `steps`: (x0, x1, p00, p01, p11, x0_p, x1_p, pp00, pp01, pp11, dt, decay)
    Returns smoothed [(x0, x1, p00, p11), ...].
    """
    n = len(steps)
    if n == 0:
        return []
    out = [(0.0, 0.0, 0.0, 0.0)] * n
    xs0, xs1, ps00, ps01, ps11 = steps[-1][0], steps[-1][1], steps[-1][2], steps[-1][3], steps[-1][4]
    out[-1] = (xs0, xs1, ps00, ps11)

    for k in range(n - 2, -1, -1):
        xf0, xf1, pf00, pf01, pf11, _, _, _, _, _, _, _ = steps[k]
        _, _, _, _, _, xp0, xp1, pp00, pp01, pp11, dt_n, decay_n = steps[k + 1]
        if dt_n <= 0.0 or dt_n > 15.0:
            xs0, xs1, ps00, ps01, ps11 = xf0, xf1, pf00, pf01, pf11
            out[k] = (xs0, xs1, ps00, ps11)
            continue
        a00 = pf00 + pf01 * dt_n
        a01 = pf01 * decay_n
        a10 = pf01 + pf11 * dt_n
        a11 = pf11 * decay_n
        det = pp00 * pp11 - pp01 * pp01
        if abs(det) < 1e-12:
            xs0, xs1, ps00, ps01, ps11 = xf0, xf1, pf00, pf01, pf11
            out[k] = (xs0, xs1, ps00, ps11)
            continue
        inv_det = 1.0 / det
        ip00, ip01, ip11 = pp11 * inv_det, -pp01 * inv_det, pp00 * inv_det
        c00 = a00 * ip00 + a01 * ip01
        c01 = a00 * ip01 + a01 * ip11
        c10 = a10 * ip00 + a11 * ip01
        c11 = a10 * ip01 + a11 * ip11

        dx0 = xs0 - xp0
        dx1 = xs1 - xp1
        xs0_new = xf0 + c00 * dx0 + c01 * dx1
        xs1_new = xf1 + c10 * dx0 + c11 * dx1

        dp00 = ps00 - pp00
        dp01 = ps01 - pp01
        dp11 = ps11 - pp11
        m00 = c00 * dp00 + c01 * dp01
        m01 = c00 * dp01 + c01 * dp11
        m10 = c10 * dp00 + c11 * dp01
        m11 = c10 * dp01 + c11 * dp11

        ps00 = max(1e-6, pf00 + m00 * c00 + m01 * c01)
        ps01 = pf01 + m00 * c10 + m01 * c11
        ps11 = max(1e-6, pf11 + m10 * c10 + m11 * c11)
        xs0, xs1 = xs0_new, xs1_new
        out[k] = (xs0, xs1, ps00, ps11)
    return out


def kalman_2d_filter_trip(
    points: list[dict],
    vehicle_type: str,
    q_accel: float,
    chi2_pos_gate: float,
    q_speed_jerk: float,
    chi2_speed_gate: float,
) -> dict:
    """
    2D Constant-Velocity Kalman + RTS Smoother (position) + 1D Speed-Accel
    Kalman + RTS Smoother (speed) with Mahalanobis gating and ZUPT + speed-fusion distance.
    """
    max_reasonable = MAX_REASONABLE_SPEED_KMH[vehicle_type]
    pts = [
        p for p in points
        if 0.0 <= p["h_acc"] <= 100.0
        and math.isfinite(p["x_m"])
        and math.isfinite(p["y_m"])
    ]
    pts.sort(key=lambda p: p["t_rel"])
    if len(pts) < 2:
        return {
            "distance_m": 0.0,
            "max_speed_kmh": None,
            "filtered_speeds": [],
            "rejected_pos_outliers": 0,
            "rejected_speed_outliers": 0,
        }

    # --- Pass A: 2D Position-Velocity Kalman + RTS ---
    p0 = pts[0]
    px, py = float(p0["x_m"]), float(p0["y_m"])
    vx, vy = 0.0, 0.0
    sig0 = max(3.0, p0["h_acc"] / 1.4)
    p00_x = p00_y = sig0 * sig0
    p01_x = p01_y = 0.0
    p11_x = p11_y = 100.0
    last_t = p0["t_rel"]

    steps_x = [(px, vx, p00_x, p01_x, p11_x, px, vx, p00_x, p01_x, p11_x, 0.0, 1.0)]
    steps_y = [(py, vy, p00_y, p01_y, p11_y, py, vy, p00_y, p01_y, p11_y, 0.0, 1.0)]
    pos_meta = [(p0["t_rel"], p0["h_acc"], p0["speed_kmh"], p0["s_acc"])]
    rejected_pos = 0
    q2 = q_accel * q_accel

    for cur in pts[1:]:
        dt = cur["t_rel"] - last_t
        if dt <= 0.0:
            continue
        if dt > 15.0:
            vx = vy = 0.0
            max_move = (max_reasonable / 3.6) * dt * 0.5
            add_var = min(max_move * max_move, 1e8)
            pp00_x, pp01_x, pp11_x = p00_x + add_var, 0.0, 100.0
            pp00_y, pp01_y, pp11_y = p00_y + add_var, 0.0, 100.0
            px_pred, py_pred = px, py
            vx_pred, vy_pred = 0.0, 0.0
        else:
            dt2 = dt * dt
            dt3 = 0.5 * dt2 * dt
            dt4 = 0.25 * dt2 * dt2
            px_pred = px + vx * dt
            py_pred = py + vy * dt
            vx_pred, vy_pred = vx, vy
            pp00_x = p00_x + 2.0 * dt * p01_x + dt2 * p11_x + q2 * dt4
            pp01_x = p01_x + dt * p11_x + q2 * dt3
            pp11_x = p11_x + q2 * dt2
            pp00_y = p00_y + 2.0 * dt * p01_y + dt2 * p11_y + q2 * dt4
            pp01_y = p01_y + dt * p11_y + q2 * dt3
            pp11_y = p11_y + q2 * dt2

        zx, zy = float(cur["x_m"]), float(cur["y_m"])
        sig_m = max(2.5, cur["h_acc"] / 1.4)
        rm = sig_m * sig_m
        yx = zx - px_pred
        yy = zy - py_pred
        sx = pp00_x + rm
        sy = pp00_y + rm
        maha2 = (yx * yx) / sx + (yy * yy) / sy

        raw_jump_spd = math.hypot(zx - px, zy - py) / dt * 3.6
        if raw_jump_spd > max_reasonable * 1.15 or (dt <= 15.0 and maha2 > chi2_pos_gate):
            rejected_pos += 1
            continue

        kx0, kx1 = pp00_x / sx, pp01_x / sx
        px = px_pred + kx0 * yx
        vx = vx_pred + kx1 * yx
        p11_x = pp11_x - kx1 * pp01_x
        p01_x = pp01_x - kx0 * pp01_x
        p00_x = (1.0 - kx0) * pp00_x

        ky0, ky1 = pp00_y / sy, pp01_y / sy
        py = py_pred + ky0 * yy
        vy = vy_pred + ky1 * yy
        p11_y = pp11_y - ky1 * pp01_y
        p01_y = pp01_y - ky0 * pp01_y
        p00_y = (1.0 - ky0) * pp00_y

        last_t = cur["t_rel"]
        steps_x.append((px, vx, p00_x, p01_x, p11_x, px_pred, vx_pred, pp00_x, pp01_x, pp11_x, dt, 1.0))
        steps_y.append((py, vy, p00_y, p01_y, p11_y, py_pred, vy_pred, pp00_y, pp01_y, pp11_y, dt, 1.0))
        pos_meta.append((cur["t_rel"], cur["h_acc"], cur["speed_kmh"], cur["s_acc"]))

    rts_x = _rts_2x2_backward(steps_x)
    rts_y = _rts_2x2_backward(steps_y)

    # --- Pass B: 1D Speed-Acceleration Kalman + RTS ---
    speed_pts = [
        p for p in points
        if 0.0 <= p["h_acc"] <= 60.0
        and math.isfinite(p["speed_kmh"])
        and 0.0 <= p["speed_kmh"] <= max_reasonable * 1.35
    ]
    speed_pts.sort(key=lambda p: p["t_rel"])

    filtered_speeds = []
    rejected_spd = 0
    qj2 = q_speed_jerk * q_speed_jerk
    if speed_pts:
        sp0 = speed_pts[0]
        vs = min(sp0["speed_kmh"], max_reasonable) / 3.6
        a_s = 0.0
        sig_v0 = max(0.5, (sp0["s_acc"] if sp0["s_acc"] > 0 else max(1.0, sp0["h_acc"] * 0.12)))
        s00, s01, s11 = sig_v0 * sig_v0, 0.0, 4.0
        last_ts = sp0["t_rel"]
        steps_spd = []
        spd_times = []
        if vs * 3.6 <= max_reasonable:
            steps_spd.append((vs, a_s, s00, s01, s11, vs, a_s, s00, s01, s11, 0.0, 1.0))
            spd_times.append(sp0["t_rel"])

        for cur in speed_pts[1:]:
            dt = cur["t_rel"] - last_ts
            if dt <= 0.0:
                continue
            if dt > 12.0:
                v_raw = cur["speed_kmh"] / 3.6
                if cur["speed_kmh"] > max_reasonable:
                    rejected_spd += 1
                    continue
                sig_v = max(0.4, cur["s_acc"] if cur["s_acc"] > 0 else max(0.8, cur["h_acc"] * 0.12))
                vs, a_s = v_raw, 0.0
                s00, s01, s11 = sig_v * sig_v, 0.0, 4.0
                last_ts = cur["t_rel"]
                steps_spd.append((vs, a_s, s00, s01, s11, vs, a_s, s00, s01, s11, dt, 1.0))
                spd_times.append(cur["t_rel"])
                continue

            decay = 0.85 ** dt
            vs_pred = vs + a_s * dt
            as_pred = a_s * decay
            s00_p = s00 + 2.0 * dt * s01 + dt * dt * s11 + qj2 * (dt ** 3) / 3.0
            s01_p = decay * (s01 + dt * s11) + qj2 * (dt * dt) * 0.5
            s11_p = decay * decay * s11 + qj2 * dt

            z_v = cur["speed_kmh"] / 3.6
            sig_v = max(0.35, cur["s_acc"]) if cur["s_acc"] >= 0 else max(0.8, cur["h_acc"] * 0.15)
            R_v = sig_v * sig_v
            innov = z_v - vs_pred
            S_v = s00_p + R_v
            maha2_v = (innov * innov) / S_v

            if cur["speed_kmh"] > max_reasonable or maha2_v > chi2_speed_gate:
                rejected_spd += 1
                continue

            kv0, kv1 = s00_p / S_v, s01_p / S_v
            vs = max(0.0, vs_pred + kv0 * innov)
            a_s = as_pred + kv1 * innov
            s11 = s11_p - kv1 * s01_p
            s01 = s01_p - kv0 * s01_p
            s00 = (1.0 - kv0) * s00_p
            last_ts = cur["t_rel"]
            steps_spd.append((vs, a_s, s00, s01, s11, vs_pred, as_pred, s00_p, s01_p, s11_p, dt, decay))
            spd_times.append(cur["t_rel"])

        rts_spd = _rts_2x2_backward(steps_spd)
        for t_s, (vs_r, as_r, s00_r, s11_r) in zip(spd_times, rts_spd):
            filtered_speeds.append({
                "t_rel": t_s,
                "v_ms": max(0.0, vs_r),
                "a_ms2": as_r,
                "v_std_ms": math.sqrt(max(1e-4, s00_r)),
                "a_std_ms2": math.sqrt(max(1e-4, s11_r)),
            })

    # Compute RTS distance with ZUPT (Zero-Velocity Update) + speed-integral fusion
    total_dist = 0.0
    if len(rts_x) >= 2:
        spd_idx = 0
        for k in range(1, len(rts_x)):
            t_prev = pos_meta[k - 1][0]
            t_cur = pos_meta[k][0]
            dt = t_cur - t_prev
            if dt <= 0.0:
                continue
            dx = rts_x[k][0] - rts_x[k - 1][0]
            dy = rts_y[k][0] - rts_y[k - 1][0]
            d_pos = math.hypot(dx, dy)
            v_pos_avg = 0.5 * (math.hypot(rts_x[k - 1][1], rts_y[k - 1][1]) + math.hypot(rts_x[k][1], rts_y[k][1]))
            v_1d = None
            while spd_idx + 1 < len(filtered_speeds) and filtered_speeds[spd_idx + 1]["t_rel"] <= t_cur:
                spd_idx += 1
            if filtered_speeds and abs(filtered_speeds[spd_idx]["t_rel"] - t_cur) <= 3.0 and spd_idx > 0:
                v_1d = 0.5 * (filtered_speeds[spd_idx - 1]["v_ms"] + filtered_speeds[spd_idx]["v_ms"])
                v_1d_std = max(0.3, filtered_speeds[spd_idx]["v_std_ms"])
            else:
                v_1d_std = 3.0

            v_eff = v_1d if v_1d is not None else v_pos_avg
            pos_unc = math.sqrt(max(0.5, rts_x[k - 1][2] + rts_y[k - 1][2] + rts_x[k][2] + rts_y[k][2]))
            if v_eff < 0.75 and d_pos < max(3.0, 1.15 * pos_unc):
                continue

            if dt <= 8.0 and v_1d is not None and pos_meta[k][3] >= 0:
                d_spd = max(0.0, v_1d * dt)
                var_pos = max(1.5, pos_unc * pos_unc)
                var_spd = max(0.5, (v_1d_std * dt) ** 2 + 0.15 * dt)
                w_pos = 1.0 / var_pos
                w_spd = 1.0 / var_spd
                seg_d = (w_pos * d_pos + w_spd * d_spd) / (w_pos + w_spd)
            else:
                seg_d = d_pos
            total_dist += seg_d

    reliable_spds = [s["v_ms"] * 3.6 for s in filtered_speeds if s["v_std_ms"] <= 2.5]
    max_spd_kmh = max(reliable_spds) if reliable_spds else None

    return {
        "distance_m": total_dist,
        "max_speed_kmh": max_spd_kmh,
        "filtered_speeds": filtered_speeds,
        "rejected_pos_outliers": rejected_pos,
        "rejected_speed_outliers": rejected_spd,
    }


def vnext_driving_dynamics(
    filtered_speeds: list[dict],
    distance_km: float,
    acc_thresh: float,
    brk_thresh: float,
    z_unc: float,
    min_episode_sec: float = 0.8,
) -> dict | None:
    if len(filtered_speeds) < 2:
        return None
    analyzed = 0.0
    idle = 0.0
    mv_sum = 0.0
    mv_dur = 0.0
    pos_acc_sq = 0.0
    pos_acc_dur = 0.0

    hard_acc = 0
    hard_brk = 0
    acc_dur_cur = 0.0
    brk_dur_cur = 0.0
    acc_counted = False
    brk_counted = False

    for prev, cur in zip(filtered_speeds[:-1], filtered_speeds[1:]):
        dt = cur["t_rel"] - prev["t_rel"]
        if dt < 0.4 or dt > 8.0:
            acc_dur_cur = 0.0
            brk_dur_cur = 0.0
            acc_counted = False
            brk_counted = False
            continue
        analyzed += dt
        avg_kmh = 0.5 * (prev["v_ms"] + cur["v_ms"]) * 3.6
        if avg_kmh < 4.0:
            idle += dt
        else:
            mv_sum += avg_kmh * dt
            mv_dur += dt

        # Propagate velocity uncertainty or use Kalman acceleration + uncertainty
        dv_ms = cur["v_ms"] - prev["v_ms"]
        a_seg = dv_ms / dt
        sig_a_seg = math.sqrt(prev["v_std_ms"]**2 + cur["v_std_ms"]**2) / dt
        # Blend Kalman instantaneous state accel with segment derivative
        a_est = 0.5 * a_seg + 0.5 * cur["a_ms2"]
        sig_a = min(sig_a_seg, max(0.25, cur["a_std_ms2"]))

        a_lower = a_est - z_unc * sig_a
        a_upper = a_est + z_unc * sig_a

        if a_lower >= acc_thresh:
            acc_dur_cur += dt
            brk_dur_cur = 0.0
            brk_counted = False
            if acc_dur_cur >= min_episode_sec and not acc_counted:
                hard_acc += 1
                acc_counted = True
        elif a_upper <= brk_thresh:
            brk_dur_cur += dt
            acc_dur_cur = 0.0
            acc_counted = False
            if brk_dur_cur >= min_episode_sec and not brk_counted:
                hard_brk += 1
                brk_counted = True
        else:
            if a_est < 0.8:
                acc_dur_cur = 0.0
                acc_counted = False
            if a_est > -0.8:
                brk_dur_cur = 0.0
                brk_counted = False

        if a_est > 0.0:
            # Bias-corrected positive acceleration energy (subtract expected noise floor variance)
            net_a2 = max(0.0, a_est * a_est - 0.5 * sig_a * sig_a)
            pos_acc_sq += net_a2 * dt
            pos_acc_dur += dt

    if analyzed < 60.0:
        return None
    return {
        "mean_moving_speed_kmh": mv_sum / mv_dur if mv_dur > 0 else 0.0,
        "idle_ratio": idle / analyzed,
        "hard_acc": hard_acc,
        "hard_brk": hard_brk,
        "acc_rms": math.sqrt(pos_acc_sq / pos_acc_dur) if pos_acc_dur > 0 else 0.0,
        "analyzed_sec": analyzed,
        "distance_km": distance_km,
    }


def vnext_elevation(points: list[dict], ref_dist_km: float, q_grade: float = 0.0035, deadband_m: float = 2.8) -> dict | None:
    """Distance-indexed 1D Kalman + RTS Smoother for altitude + conservative hysteresis."""
    if ref_dist_km <= 0:
        return None
    pts = [
        p for p in points
        if p.get("alt_m") is not None
        and math.isfinite(p["alt_m"])
        and 0.0 <= p["h_acc"] <= 100.0
        and 0.0 <= p["v_acc"] <= 20.0
    ]
    pts.sort(key=lambda p: p["t_rel"])
    if len(pts) < 2:
        return None

    x_alt = pts[0]["alt_m"]
    grade = 0.0
    p00 = max(4.0, pts[0]["v_acc"] ** 2)
    p01 = 0.0
    p11 = 0.01  # grade variance (10% std)
    steps = [(x_alt, grade, p00, p01, p11, x_alt, grade, p00, p01, p11, 0.0, 1.0)]
    analyzed_dist = 0.0
    prev = pts[0]
    qg2 = q_grade * q_grade

    for cur in pts[1:]:
        seg_d = math.hypot(cur["x_m"] - prev["x_m"], cur["y_m"] - prev["y_m"])
        prev = cur
        if not math.isfinite(seg_d) or seg_d <= 0.5 or seg_d > 500.0:
            continue
        ds = min(seg_d, 100.0)
        decay = 0.99 ** ds
        x_pred = x_alt + grade * ds
        g_pred = grade * decay
        pp00 = p00 + 2.0 * ds * p01 + ds * ds * p11 + qg2 * (ds ** 3) / 3.0
        pp01 = decay * (p01 + ds * p11) + qg2 * (ds * ds) * 0.5
        pp11 = decay * decay * p11 + qg2 * ds

        R = max(2.0, cur["v_acc"] / 1.2) ** 2
        innov = cur["alt_m"] - x_pred
        S = pp00 + R
        k0, k1 = pp00 / S, pp01 / S
        x_alt = x_pred + k0 * innov
        grade = float(np.clip(g_pred + k1 * innov, -0.25, 0.25))
        p11 = pp11 - k1 * pp01
        p01 = pp01 - k0 * pp01
        p00 = (1.0 - k0) * pp00
        analyzed_dist += seg_d
        # Cap ds in RTS so _rts_2x2_backward accepts segments up to 500m via normalized scale
        steps.append((x_alt, grade, p00, p01, p11, x_pred, g_pred, pp00, pp01, pp11, ds / 10.0, decay))

    # Backward RTS using normalized ds/10 in steps (Wait: keep exact ds in steps by simple local RTS)
    # Run exact distance-indexed RTS directly on steps with real ds:
    n_s = len(steps)
    sm_alts = [s[0] for s in steps]
    sm_stds = [math.sqrt(max(0.25, s[2])) for s in steps]
    if n_s >= 2:
        xs0, xs1, ps00, ps01, ps11 = steps[-1][0], steps[-1][1], steps[-1][2], steps[-1][3], steps[-1][4]
        for k in range(n_s - 2, -1, -1):
            xf0, xf1, pf00, pf01, pf11, _, _, _, _, _, _, _ = steps[k]
            _, _, _, _, _, xp0, xp1, pp00, pp01, pp11, ds_scaled, dec_n = steps[k + 1]
            ds_n = ds_scaled * 10.0
            a00, a01 = pf00 + pf01 * ds_n, pf01 * dec_n
            a10, a11 = pf01 + pf11 * ds_n, pf11 * dec_n
            det = pp00 * pp11 - pp01 * pp01
            if abs(det) < 1e-12:
                xs0, xs1, ps00, ps01, ps11 = xf0, xf1, pf00, pf01, pf11
            else:
                inv_d = 1.0 / det
                ip00, ip01, ip11 = pp11 * inv_d, -pp01 * inv_d, pp00 * inv_d
                c00, c01 = a00 * ip00 + a01 * ip01, a00 * ip01 + a01 * ip11
                c10, c11 = a10 * ip00 + a11 * ip01, a10 * ip01 + a11 * ip11
                dx0, dx1 = xs0 - xp0, xs1 - xp1
                xs0 = xf0 + c00 * dx0 + c01 * dx1
                xs1 = xf1 + c10 * dx0 + c11 * dx1
                dp00, dp01, dp11 = ps00 - pp00, ps01 - pp01, ps11 - pp11
                m00, m01 = c00 * dp00 + c01 * dp01, c00 * dp01 + c01 * dp11
                m10, m11 = c10 * dp00 + c11 * dp01, c10 * dp01 + c11 * dp11
                ps00 = max(0.25, pf00 + m00 * c00 + m01 * c01)
                ps01 = pf01 + m00 * c10 + m01 * c11
                ps11 = max(1e-6, pf11 + m10 * c10 + m11 * c11)
            sm_alts[k] = xs0
            sm_stds[k] = math.sqrt(ps00)

    last_ext = sm_alts[0]
    gain = 0.0
    loss = 0.0
    for alt_s, std_s in zip(sm_alts[1:], sm_stds[1:]):
        thresh = max(deadband_m, 1.5 * std_s)
        diff = alt_s - last_ext
        if diff >= thresh:
            gain += diff
            last_ext = alt_s
        elif diff <= -thresh:
            loss += (-diff)
            last_ext = alt_s

    cov = min(1.0, analyzed_dist / (ref_dist_km * 1000.0))
    if analyzed_dist < 300.0 or cov < 0.5:
        return None
    return {"gain_m": gain, "loss_m": loss, "coverage": cov}


# ---------------------------------------------------------------------------
# 4. Synthetic Ground-Truth Trip Generator (600 trips: Moto / Voiture / Velo)
# ---------------------------------------------------------------------------
def generate_synthetic_trip(vehicle_type: str, scenario: str, seed_idx: int) -> dict:
    rng = np.random.default_rng(10_000 + seed_idx)
    if vehicle_type == "velo":
        cruise_range = {"urban": (14, 22), "periurban": (18, 28), "highway": (24, 36)}[scenario]
        max_acc, max_brk = 1.8, -2.8
    elif vehicle_type == "moto":
        cruise_range = {"urban": (28, 48), "periurban": (45, 72), "highway": (70, 105)}[scenario]
        max_acc, max_brk = 3.6, -4.6
    else:
        cruise_range = {"urban": (25, 45), "periurban": (50, 80), "highway": (85, 125)}[scenario]
        max_acc, max_brk = 3.0, -4.2

    duration_s = int(rng.integers(360, 1500))
    t = np.arange(0, duration_s, 1.0)
    v_true_ms = np.zeros(duration_s)
    heading = np.zeros(duration_s)
    alt_true = np.zeros(duration_s)

    target_v = rng.uniform(*cruise_range) / 3.6
    cur_v = 0.0
    cur_h = rng.uniform(0, 2 * math.pi)
    cur_alt = 300.0
    true_hard_acc = 0
    true_hard_brk = 0
    acc_ep = False
    brk_ep = False

    # Thresholds for ground-truth event definition (realistic physical events)
    gt_acc_thr = {"moto": 2.4, "voiture": 2.1, "velo": 1.5}[vehicle_type]
    gt_brk_thr = {"moto": -2.9, "voiture": -2.6, "velo": -2.2}[vehicle_type]

    i = 0
    while i < duration_s:
        seg_len = int(rng.integers(12, 45))
        r = rng.random()
        if scenario == "urban" and r < 0.25:
            # Stop / red light
            desired_v = 0.0
            desired_a = rng.uniform(max_brk * 0.85, -1.0)
        elif r < 0.12:
            # Hard braking event
            desired_v = max(0.0, cur_v - rng.uniform(5.0, 14.0))
            desired_a = rng.uniform(max_brk * 1.05, gt_brk_thr - 0.35)
        elif r < 0.24:
            # Hard acceleration event
            desired_v = min(target_v * 1.15, cur_v + rng.uniform(5.0, 13.0))
            desired_a = rng.uniform(gt_acc_thr + 0.35, max_acc * 1.05)
        else:
            desired_v = target_v * rng.uniform(0.7, 1.08)
            desired_a = rng.uniform(0.6, 1.4)

        turn_rate = rng.normal(0.0, 0.025 if scenario == "urban" else 0.008)
        grade = rng.choice([0.0, 0.0, 0.02, -0.02, 0.04, -0.04])

        for _ in range(seg_len):
            if i >= duration_s:
                break
            dv = desired_v - cur_v
            if abs(dv) < 0.3:
                a = rng.normal(0.0, 0.12)
            elif dv > 0:
                a = min(abs(desired_a), dv)
            else:
                a = -min(abs(desired_a), -dv)
            a = float(np.clip(a, max_brk * 1.1, max_acc * 1.1))
            cur_v = max(0.0, cur_v + a)
            v_true_ms[i] = cur_v
            if cur_v > 1.0:
                cur_h += turn_rate + rng.normal(0.0, 0.01)
            heading[i] = cur_h
            cur_alt += cur_v * grade
            alt_true[i] = cur_alt

            if a >= gt_acc_thr:
                if not acc_ep:
                    true_hard_acc += 1
                acc_ep = True
                brk_ep = False
            elif a <= gt_brk_thr:
                if not brk_ep:
                    true_hard_brk += 1
                brk_ep = True
                acc_ep = False
            else:
                if a < 0.8:
                    acc_ep = False
                if a > -0.8:
                    brk_ep = False
            i += 1

    # Integrate true position
    x_true = np.cumsum(v_true_ms * np.cos(heading))
    y_true = np.cumsum(v_true_ms * np.sin(heading))
    true_dist_m = float(np.sum(v_true_ms))
    true_max_spd_kmh = float(np.max(v_true_ms) * 3.6)

    # True elevation gain/loss (>0.5m steps)
    true_gain = float(np.sum(np.maximum(0.0, np.diff(alt_true))))
    true_loss = float(np.sum(np.maximum(0.0, -np.diff(alt_true))))

    # Inject realistic GPS noise + urban multipath + outliers + cadence variation
    is_degraded = rng.random() < 0.35
    h_acc_base = rng.uniform(12.0, 32.0) if is_degraded else rng.uniform(4.0, 11.0)
    s_acc_base = rng.uniform(1.2, 2.8) if is_degraded else rng.uniform(0.4, 1.3)
    v_acc_base = rng.uniform(8.0, 16.0) if is_degraded else rng.uniform(4.0, 9.0)

    # AR(1) correlated position & altitude errors
    ex = np.zeros(duration_s)
    ey = np.zeros(duration_s)
    ea = np.zeros(duration_s)
    rho = 0.72
    sig_pos = h_acc_base / 1.4
    for k in range(1, duration_s):
        ex[k] = rho * ex[k - 1] + math.sqrt(1 - rho * rho) * rng.normal(0.0, sig_pos)
        ey[k] = rho * ey[k - 1] + math.sqrt(1 - rho * rho) * rng.normal(0.0, sig_pos)
        ea[k] = 0.85 * ea[k - 1] + math.sqrt(1 - 0.85**2) * rng.normal(0.0, v_acc_base)

    # Sample cadence (1Hz or 2Hz/3Hz sparse) + occasional brief dropouts
    step = int(rng.choice([1, 1, 1, 2]))
    indices = list(range(0, duration_s, step))
    # Inject 2-4 isolated GPS spikes / multipath jumps per noisy trip
    outlier_idxs = set(rng.choice(indices[2:-2], size=int(rng.integers(1, 5)), replace=False)) if len(indices) > 10 else set()

    points = []
    for idx in indices:
        h_acc = float(np.clip(h_acc_base + rng.normal(0.0, 2.0), 3.0, 65.0))
        s_acc = float(np.clip(s_acc_base + rng.normal(0.0, 0.3), 0.3, 4.5))
        v_acc = float(np.clip(v_acc_base + rng.normal(0.0, 1.5), 3.0, 22.0))
        px = float(x_true[idx] + ex[idx])
        py = float(y_true[idx] + ey[idx])
        spd_kmh = max(0.0, float(v_true_ms[idx] * 3.6 + rng.normal(0.0, s_acc * 3.6 * 0.7)))
        if idx in outlier_idxs:
            if rng.random() < 0.6:
                # Speed + jump glitch (like Trip #2 186 km/h)
                px += float(rng.choice([-1, 1]) * rng.uniform(90, 260))
                py += float(rng.choice([-1, 1]) * rng.uniform(90, 260))
                spd_kmh = float(rng.uniform(140, 290) if vehicle_type != "velo" else rng.uniform(60, 120))
            else:
                # Pure speed glitch
                spd_kmh = float(rng.uniform(135, 250) if vehicle_type != "velo" else rng.uniform(55, 110))
        points.append({
            "t_rel": float(t[idx]),
            "received_t_rel": float(t[idx]),
            "x_m": px,
            "y_m": py,
            "speed_kmh": spd_kmh,
            "h_acc": h_acc,
            "s_acc": s_acc,
            "alt_m": float(alt_true[idx] + ea[idx]),
            "v_acc": v_acc,
        })

    return {
        "vehicle_type": vehicle_type,
        "scenario": scenario,
        "true_distance_m": true_dist_m,
        "true_max_speed_kmh": true_max_spd_kmh,
        "true_hard_acc": true_hard_acc,
        "true_hard_brk": true_hard_brk,
        "true_gain_m": true_gain,
        "true_loss_m": true_loss,
        "points": points,
    }


# ---------------------------------------------------------------------------
# 5. Physics VSP Fuel Model (Moto 125cc vs Voiture)
# ---------------------------------------------------------------------------
def compute_vsp_fuel_curves() -> dict:
    """
    Physical fuel consumption L/100km vs speed (km/h) derived from longitudinal
    vehicle power: P = v * (m*g*Crr + 0.5*rho*CdA*v^2) + P_aux,
    with engine BSFC + idle fuel rate.
    """
    speeds_kmh = np.linspace(10.0, 130.0, 25)

    def l_per_100km(v_kmh, m_kg, crr, cda, p_aux_w, idle_lph, eta_drivetrain, bsfc_g_kwh, fuel_density_kg_l, v_opt_kmh):
        v = v_kmh / 3.6
        g = 9.81
        rho = 1.18  # Ouagadougou warm air density
        p_wheel = v * (m_kg * g * crr + 0.5 * rho * cda * (v ** 2))
        # Engine BSFC increases at very low load (urban) and very high RPM
        load_penalty = 1.0 + 0.28 * np.exp(-p_wheel / 4000.0) + 0.14 * np.maximum(0.0, (v_kmh - v_opt_kmh) / 55.0) ** 2
        p_eng_kw = (p_wheel / eta_drivetrain + p_aux_w) / 1000.0
        fuel_lph = idle_lph + (p_eng_kw * bsfc_g_kwh * load_penalty) / (1000.0 * fuel_density_kg_l)
        return (fuel_lph / v_kmh) * 100.0

    # Moto 125cc (Bajaj Boxer / Yamaha Crypton / TVS HLX + rider)
    moto_raw = np.array([
        l_per_100km(s, m_kg=185.0, crr=0.015, cda=0.58, p_aux_w=80.0,
                    idle_lph=0.14, eta_drivetrain=0.86, bsfc_g_kwh=310.0,
                    fuel_density_kg_l=0.745, v_opt_kmh=48.0)
        for s in speeds_kmh
    ])
    moto_min = float(np.min(moto_raw))
    moto_factors = moto_raw / moto_min

    # Voiture (compact/midsize sedan e.g. Toyota Corolla)
    car_raw = np.array([
        l_per_100km(s, m_kg=1420.0, crr=0.011, cda=0.72, p_aux_w=950.0,
                    idle_lph=0.68, eta_drivetrain=0.84, bsfc_g_kwh=255.0,
                    fuel_density_kg_l=0.745, v_opt_kmh=72.0)
        for s in speeds_kmh
    ])
    car_min = float(np.min(car_raw))
    car_factors = car_raw / car_min

    # Extract concise piecewise-linear anchor points for Swift/Kotlin implementation
    moto_anchor_speeds = [15.0, 25.0, 35.0, 48.0, 65.0, 85.0, 105.0]
    car_anchor_speeds = [15.0, 27.5, 45.0, 72.5, 95.0, 120.0]
    moto_anchors = [[float(s), round(float(np.interp(s, speeds_kmh, moto_factors)), 3)] for s in moto_anchor_speeds]
    car_anchors = [[float(s), round(float(np.interp(s, speeds_kmh, car_factors)), 3)] for s in car_anchor_speeds]

    return {
        "speeds_kmh": [float(x) for x in speeds_kmh],
        "moto_l_per_100": [round(float(x), 3) for x in moto_raw],
        "car_l_per_100": [round(float(x), 3) for x in car_raw],
        "moto_factors": [round(float(x), 3) for x in moto_factors],
        "car_factors": [round(float(x), 3) for x in car_factors],
        "moto_anchors": moto_anchors,
        "car_anchors": car_anchors,
        "baseline_anchors": [list(x) for x in BASELINE_SPEED_FUEL_ANCHORS],
    }


# ---------------------------------------------------------------------------
# 6. Optimization & Evaluation Loop
# ---------------------------------------------------------------------------
def evaluate_dataset(trips: list[dict], params_by_vehicle: dict) -> dict:
    res = {}
    for vt in ["moto", "voiture", "velo"]:
        sub = [t for t in trips if t["vehicle_type"] == vt]
        p = params_by_vehicle[vt]

        base_dist_errs, vnext_dist_errs = [], []
        base_spd_errs, vnext_spd_errs = [], []
        base_tp, base_fp, base_fn = 0, 0, 0
        vn_tp, vn_fp, vn_fn = 0, 0, 0
        base_elev_errs, vn_elev_errs = [], []

        for tr in sub:
            pts = tr["points"]
            bm = baseline_trip_metrics(pts, vt)
            vm = kalman_2d_filter_trip(
                pts, vt,
                q_accel=p["q_accel"],
                chi2_pos_gate=p["chi2_pos_gate"],
                q_speed_jerk=p["q_speed_jerk"],
                chi2_speed_gate=p["chi2_speed_gate"],
            )
            td = max(1.0, tr["true_distance_m"])
            base_dist_errs.append(abs(bm["distance_m"] - td) / td * 100.0)
            vnext_dist_errs.append(abs(vm["distance_m"] - td) / td * 100.0)

            if bm["max_speed_kmh"] is not None:
                base_spd_errs.append(abs(bm["max_speed_kmh"] - tr["true_max_speed_kmh"]))
            if vm["max_speed_kmh"] is not None:
                vnext_spd_errs.append(abs(vm["max_speed_kmh"] - tr["true_max_speed_kmh"]))

            # Dynamics events (sum of hard_acc + hard_brk)
            bd = baseline_driving_dynamics(pts, vt, bm["distance_m"] / 1000.0)
            vd = vnext_driving_dynamics(
                vm["filtered_speeds"],
                vm["distance_m"] / 1000.0,
                acc_thresh=p["dyn_acc_thresh"],
                brk_thresh=p["dyn_brk_thresh"],
                z_unc=p["dyn_z_unc"],
                min_episode_sec=p["dyn_min_sec"],
            )
            true_ev = tr["true_hard_acc"] + tr["true_hard_brk"]
            b_ev = (bd["hard_acc"] + bd["hard_brk"]) if bd else 0
            v_ev = (vd["hard_acc"] + vd["hard_brk"]) if vd else 0
            base_tp += min(true_ev, b_ev)
            base_fp += max(0, b_ev - true_ev)
            base_fn += max(0, true_ev - b_ev)
            vn_tp += min(true_ev, v_ev)
            vn_fp += max(0, v_ev - true_ev)
            vn_fn += max(0, true_ev - v_ev)

            # Elevation gain error
            be = baseline_elevation(pts, max(0.1, bm["distance_m"] / 1000.0))
            ve = vnext_elevation(pts, max(0.1, vm["distance_m"] / 1000.0))
            if be is not None and tr["true_gain_m"] > 5.0:
                base_elev_errs.append(abs(be["gain_m"] - tr["true_gain_m"]) / tr["true_gain_m"] * 100.0)
            if ve is not None and tr["true_gain_m"] > 5.0:
                vn_elev_errs.append(abs(ve["gain_m"] - tr["true_gain_m"]) / tr["true_gain_m"] * 100.0)

        def f1(tp, fp, fn):
            prec = tp / max(1, tp + fp)
            rec = tp / max(1, tp + fn)
            return round(prec, 4), round(rec, 4), round(2 * prec * rec / max(1e-9, prec + rec), 4)

        b_p, b_r, b_f1 = f1(base_tp, base_fp, base_fn)
        v_p, v_r, v_f1 = f1(vn_tp, vn_fp, vn_fn)

        res[vt] = {
            "n_trips": len(sub),
            "baseline_distance_mape_pct": round(float(np.mean(base_dist_errs)), 3),
            "vnext_distance_mape_pct": round(float(np.mean(vnext_dist_errs)), 3),
            "baseline_distance_p95_err_pct": round(float(np.percentile(base_dist_errs, 95)), 3),
            "vnext_distance_p95_err_pct": round(float(np.percentile(vnext_dist_errs, 95)), 3),
            "baseline_max_speed_mae_kmh": round(float(np.mean(base_spd_errs)), 3) if base_spd_errs else None,
            "vnext_max_speed_mae_kmh": round(float(np.mean(vnext_spd_errs)), 3) if vnext_spd_errs else None,
            "baseline_max_speed_p95_err_kmh": round(float(np.percentile(base_spd_errs, 95)), 3) if base_spd_errs else None,
            "vnext_max_speed_p95_err_kmh": round(float(np.percentile(vnext_spd_errs, 95)), 3) if vnext_spd_errs else None,
            "baseline_events": {"precision": b_p, "recall": b_r, "f1": b_f1, "fp": base_fp, "fn": base_fn},
            "vnext_events": {"precision": v_p, "recall": v_r, "f1": v_f1, "fp": vn_fp, "fn": vn_fn},
            "baseline_elev_gain_mape_pct": round(float(np.mean(base_elev_errs)), 2) if base_elev_errs else None,
            "vnext_elev_gain_mape_pct": round(float(np.mean(vn_elev_errs)), 2) if vn_elev_errs else None,
        }
    return res


def optimize_vehicle_params(train_trips: list[dict]) -> dict:
    best_params = {}
    for vt in ["moto", "voiture", "velo"]:
        sub = [t for t in train_trips if t["vehicle_type"] == vt]
        # Grid search Kalman Q and Mahalanobis gates
        best_score = 1e9
        best_kf = None
        for q_acc in [0.5, 0.9, 1.4]:
            for chi2_pos in [9.21, 13.82, 18.42]:  # 2-DOF chi2: p=0.01, 0.001, 0.0001
                for q_jerk in [1.4, 2.2, 3.0]:
                    for chi2_spd in [9.0, 13.0]:
                        d_errs, s_errs = [], []
                        for tr in sub[:25]:
                            vm = kalman_2d_filter_trip(tr["points"], vt, q_acc, chi2_pos, q_jerk, chi2_spd)
                            d_errs.append(abs(vm["distance_m"] - tr["true_distance_m"]) / tr["true_distance_m"] * 100.0)
                            if vm["max_speed_kmh"] is not None:
                                s_errs.append(abs(vm["max_speed_kmh"] - tr["true_max_speed_kmh"]))
                        loss = float(np.mean(d_errs)) + 0.35 * (float(np.mean(s_errs)) if s_errs else 20.0)
                        if loss < best_score:
                            best_score = loss
                            best_kf = {
                                "q_accel": q_acc,
                                "chi2_pos_gate": chi2_pos,
                                "q_speed_jerk": q_jerk,
                                "chi2_speed_gate": chi2_spd,
                            }
        print(f"  [{vt}] KF grid done, running dynamics grid...", flush=True)

        # Optimize driving dynamics thresholds on filtered speeds
        cached_speeds = [
            (tr, kalman_2d_filter_trip(tr["points"], vt, **best_kf))
            for tr in sub
        ]
        best_f1 = -1.0
        best_dyn = None
        acc_grid = [1.2, 1.5, 1.8, 2.1, 2.4] if vt != "velo" else [0.9, 1.1, 1.3, 1.5]
        brk_grid = [-1.5, -1.8, -2.2, -2.6] if vt != "velo" else [-1.2, -1.5, -1.8, -2.1]
        for a_th in acc_grid:
            for b_th in brk_grid:
                for z_u in [0.0, 0.35, 0.7]:
                    for m_sec in [0.5, 0.8, 1.2]:
                        tp = fp = fn = 0
                        for tr, vm in cached_speeds:
                            vd = vnext_driving_dynamics(
                                vm["filtered_speeds"],
                                vm["distance_m"] / 1000.0,
                                acc_thresh=a_th,
                                brk_thresh=b_th,
                                z_unc=z_u,
                                min_episode_sec=m_sec,
                            )
                            true_ev = tr["true_hard_acc"] + tr["true_hard_brk"]
                            v_ev = (vd["hard_acc"] + vd["hard_brk"]) if vd else 0
                            tp += min(true_ev, v_ev)
                            fp += max(0, v_ev - true_ev)
                            fn += max(0, true_ev - v_ev)
                        prec = tp / max(1, tp + fp)
                        rec = tp / max(1, tp + fn)
                        f1_val = 2 * prec * rec / max(1e-9, prec + rec)
                        if f1_val > best_f1:
                            best_f1 = f1_val
                            best_dyn = {
                                "dyn_acc_thresh": a_th,
                                "dyn_brk_thresh": b_th,
                                "dyn_z_unc": z_u,
                                "dyn_min_sec": m_sec,
                            }

        best_params[vt] = {**best_kf, **best_dyn}
        print(f"[Opt {vt}] best KF={best_kf} best Dyn={best_dyn} train_F1={best_f1:.3f}")
    return best_params


def analyze_real_trips(real_data: dict, best_params: dict) -> list[dict]:
    reports = []
    p = best_params["voiture"]  # all 15 QA trips are 'voiture'
    for tr in real_data["trips"]:
        pts = tr["points"]
        bm = baseline_trip_metrics(pts, tr["vehicle_type"])
        vm = kalman_2d_filter_trip(
            pts, tr["vehicle_type"],
            q_accel=p["q_accel"],
            chi2_pos_gate=p["chi2_pos_gate"],
            q_speed_jerk=p["q_speed_jerk"],
            chi2_speed_gate=p["chi2_speed_gate"],
        )
        bd = baseline_driving_dynamics(pts, tr["vehicle_type"], bm["distance_m"] / 1000.0, allow_unknown_sacc=True)
        vd = vnext_driving_dynamics(
            vm["filtered_speeds"],
            vm["distance_m"] / 1000.0,
            acc_thresh=p["dyn_acc_thresh"],
            brk_thresh=p["dyn_brk_thresh"],
            z_unc=p["dyn_z_unc"],
            min_episode_sec=p["dyn_min_sec"],
        )
        reports.append({
            "trip_index": tr["trip_index"],
            "point_count": tr["point_count"],
            "stored_distance_km": round(tr["stored_distance_km"], 3),
            "baseline_distance_km": round(bm["distance_m"] / 1000.0, 3),
            "vnext_distance_km": round(vm["distance_m"] / 1000.0, 3),
            "stored_max_speed_kmh": round(tr["stored_max_speed_kmh"], 1),
            "vnext_max_speed_kmh": round(vm["max_speed_kmh"], 1) if vm["max_speed_kmh"] is not None else None,
            "rejected_pos_outliers": vm["rejected_pos_outliers"],
            "rejected_speed_outliers": vm["rejected_speed_outliers"],
            "baseline_hard_events": (bd["hard_acc"] + bd["hard_brk"]) if bd else None,
            "vnext_hard_events": (vd["hard_acc"] + vd["hard_brk"]) if vd else None,
            "baseline_acc_rms": round(bd["acc_rms"], 3) if bd else None,
            "vnext_acc_rms": round(vd["acc_rms"], 3) if vd else None,
        })
    return reports


def main() -> None:
    print("Generating 600 synthetic ground-truth trips (200 moto, 200 voiture, 200 velo)...")
    scenarios = ["urban", "periurban", "highway"]
    all_synth = []
    idx = 0
    for vt in ["moto", "voiture", "velo"]:
        for k in range(200):
            all_synth.append(generate_synthetic_trip(vt, scenarios[k % 3], idx))
            idx += 1

    # 50/50 train / holdout test split stratified by vehicle type
    train_trips = [t for i, t in enumerate(all_synth) if (i % 2) == 0]
    test_trips = [t for i, t in enumerate(all_synth) if (i % 2) == 1]

    print("Optimizing Kalman & Dynamics parameters per vehicle type on train split...")
    best_params = optimize_vehicle_params(train_trips)

    print("Evaluating on strict held-out test split (300 trips)...")
    test_eval = evaluate_dataset(test_trips, best_params)
    print(json.dumps(test_eval, indent=2))

    with open("/content/real_trips_anonymized.json", "r", encoding="utf-8") as f:
        real_data = json.load(f)
    real_reports = analyze_real_trips(real_data, best_params)
    print("\nReal Trips Summary (Baseline vs V-Next):")
    for r in real_reports[:6]:
        print(" ", r)

    fuel_curves = compute_vsp_fuel_curves()

    # Plot 1: Real Trip #2 (186 km/h spike) speed before vs after Kalman
    trip2 = next(t for t in real_data["trips"] if t["trip_index"] == 2)
    vm2 = kalman_2d_filter_trip(
        trip2["points"], "voiture",
        q_accel=best_params["voiture"]["q_accel"],
        chi2_pos_gate=best_params["voiture"]["chi2_pos_gate"],
        q_speed_jerk=best_params["voiture"]["q_speed_jerk"],
        chi2_speed_gate=best_params["voiture"]["chi2_speed_gate"],
    )
    t_raw = [pt["t_rel"] / 60.0 for pt in trip2["points"] if pt["speed_kmh"] >= 0]
    v_raw = [pt["speed_kmh"] for pt in trip2["points"] if pt["speed_kmh"] >= 0]
    t_flt = [s["t_rel"] / 60.0 for s in vm2["filtered_speeds"]]
    v_flt = [s["v_ms"] * 3.6 for s in vm2["filtered_speeds"]]

    fig, axes = plt.subplots(1, 2, figsize=(13, 4.8))
    axes[0].plot(t_raw, v_raw, color="#e63946", alpha=0.55, lw=1.0, label=f"Brut GPS (max {max(v_raw):.1f} km/h)")
    axes[0].plot(t_flt, v_flt, color="#1d3557", lw=1.6, label=f"Kalman V-Next (max {max(v_flt):.1f} km/h)")
    axes[0].set_title("Trajet réel Viim #2 : suppression pointe GPS 186 km/h")
    axes[0].set_xlabel("Temps (min)")
    axes[0].set_ylabel("Vitesse (km/h)")
    axes[0].legend()
    axes[0].grid(alpha=0.25)

    # Plot 1b: VSP Fuel Curves (Moto vs Voiture vs Baseline)
    axes[1].plot(fuel_curves["speeds_kmh"], fuel_curves["moto_factors"], "o-", color="#0077b6", label="VSP Moto 125cc (opt ~48 km/h)")
    axes[1].plot(fuel_curves["speeds_kmh"], fuel_curves["car_factors"], "s-", color="#2a9d8f", label="VSP Voiture (opt ~72 km/h)")
    b_spds = [pt[0] for pt in BASELINE_SPEED_FUEL_ANCHORS]
    b_facs = [pt[1] for pt in BASELINE_SPEED_FUEL_ANCHORS]
    axes[1].plot(b_spds, b_facs, "--", color="#e76f51", lw=2.0, label="Baseline Viim v12 (unique)")
    axes[1].set_title("Facteur vitesse carburant (VSP physique)")
    axes[1].set_xlabel("Vitesse moyenne en mouvement (km/h)")
    axes[1].set_ylabel("Multiplicateur vs optimum")
    axes[1].legend()
    axes[1].grid(alpha=0.25)
    plt.tight_layout()
    plt.savefig("/content/plots/exp1_kalman_and_vsp_fuel.png", dpi=150)
    plt.close()

    # Plot 2: Benchmark bars (Distance MAPE & Events F1)
    vts = ["moto", "voiture", "velo"]
    x = np.arange(len(vts))
    w = 0.35
    fig, axes = plt.subplots(1, 2, figsize=(12, 4.5))
    axes[0].bar(x - w / 2, [test_eval[v]["baseline_distance_mape_pct"] for v in vts], w, label="Baseline v2", color="#e76f51")
    axes[0].bar(x + w / 2, [test_eval[v]["vnext_distance_mape_pct"] for v in vts], w, label="Kalman V-Next", color="#2a9d8f")
    axes[0].set_xticks(x)
    axes[0].set_xticklabels(["Moto", "Voiture", "Vélo"])
    axes[0].set_ylabel("MAPE Distance (%) ↓")
    axes[0].set_title("Erreur Distance (cible ≤ 2 %)")
    axes[0].legend()
    axes[0].grid(axis="y", alpha=0.25)

    axes[1].bar(x - w / 2, [test_eval[v]["baseline_events"]["f1"] for v in vts], w, label="Baseline v3", color="#e76f51")
    axes[1].bar(x + w / 2, [test_eval[v]["vnext_events"]["f1"] for v in vts], w, label="Kalman+Incertitude V-Next", color="#264653")
    axes[1].set_xticks(x)
    axes[1].set_xticklabels(["Moto", "Voiture", "Vélo"])
    axes[1].set_ylabel("F1-Score Événements Brusques ↑")
    axes[1].set_ylim(0, 1.05)
    axes[1].set_title("Détection Freinages / Accélérations Brusques")
    axes[1].legend()
    axes[1].grid(axis="y", alpha=0.25)
    plt.tight_layout()
    plt.savefig("/content/plots/exp1_benchmark_metrics.png", dpi=150)
    plt.close()

    out = {
        "best_params_by_vehicle": best_params,
        "synthetic_holdout_eval": test_eval,
        "real_trips_comparison": real_reports,
        "vsp_fuel_curves": fuel_curves,
    }
    with open("/content/exp1_results.json", "w", encoding="utf-8") as f:
        json.dump(out, f, indent=2)
    print("\nSaved /content/exp1_results.json and plots.")


if __name__ == "__main__":
    main()
