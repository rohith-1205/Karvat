"""Train and evaluate Karvat's Logistic Regression posture classifier with Leave-One-Subject-Out CV."""

from __future__ import annotations

import argparse
import json
from dataclasses import dataclass
from datetime import date
from pathlib import Path
import sys
import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt
import numpy as np
import pandas as pd
from scipy.optimize import minimize

# Allow running either as `python ml/train_eval.py` or `python -m ml.train_eval`.
ML_DIR = Path(__file__).resolve().parent
if str(ML_DIR) not in sys.path:
    sys.path.insert(0, str(ML_DIR))

from check_dataset import APPENDED_FEATURE_COLS, FEATURE_COLS, FEATURE_COLS_12, load_dataset, build_summary, print_report

CLASSES = ["SUPINE", "LEFT_SIDE", "RIGHT_SIDE"]
RAW_TO_CANONICAL = {
    "SUPINE": "SUPINE",
    "LEFT": "LEFT_SIDE",
    "RIGHT": "RIGHT_SIDE",
}
C_GRID = [0.1, 1.0, 10.0]


@dataclass
class LinearModelParams:
    mean: np.ndarray
    scale: np.ndarray
    weights: np.ndarray  # shape (n_classes, n_features)
    bias: np.ndarray     # shape (n_classes,)


def softmax(logits: np.ndarray) -> np.ndarray:
    shifted = logits - np.max(logits, axis=1, keepdims=True)
    exp_vals = np.exp(shifted)
    return exp_vals / np.sum(exp_vals, axis=1, keepdims=True)


def fit_multinomial_lr(X: np.ndarray, y_idx: np.ndarray, c_value: float) -> LinearModelParams:
    """
    Fit StandardScaler + balanced multinomial Logistic Regression.
    Uses scikit-learn when available, and falls back to an equivalent L-BFGS-B
    L2-regularized multinomial objective in SciPy when sklearn is not installed.
    """
    try:
        from sklearn.linear_model import LogisticRegression
        from sklearn.preprocessing import StandardScaler

        scaler = StandardScaler()
        x_scaled = scaler.fit_transform(X)
        clf = LogisticRegression(
            C=c_value,
            class_weight="balanced",
            max_iter=1000,
            random_state=42,
        )
        clf.fit(x_scaled, y_idx)
        return LinearModelParams(
            mean=scaler.mean_.astype(float),
            scale=np.where(scaler.scale_ == 0.0, 1.0, scaler.scale_).astype(float),
            weights=clf.coef_.astype(float),
            bias=clf.intercept_.astype(float),
        )
    except ImportError:
        mean = X.mean(axis=0)
        std = X.std(axis=0)
        scale = np.where(std < 1e-8, 1.0, std)
        x_scaled = (X - mean) / scale

        n_samples, n_features = x_scaled.shape
        n_classes = len(CLASSES)
        counts = np.bincount(y_idx, minlength=n_classes).astype(float)
        # Balanced class weights match sklearn's n_samples / (n_classes * count_c).
        class_weights = n_samples / (n_classes * np.maximum(counts, 1.0))
        sample_weights = class_weights[y_idx]
        y_one_hot = np.eye(n_classes)[y_idx]

        def loss_and_grad(theta: np.ndarray) -> tuple[float, np.ndarray]:
            w = theta[: n_classes * n_features].reshape(n_classes, n_features)
            b = theta[n_classes * n_features :]
            logits = x_scaled @ w.T + b
            probs = softmax(logits)
            log_probs = np.log(np.clip(probs, 1e-12, 1.0))
            ce_loss = -np.sum(sample_weights[:, None] * y_one_hot * log_probs)
            reg_loss = 0.5 / c_value * np.sum(w * w)
            total_loss = ce_loss + reg_loss

            diff = (probs - y_one_hot) * sample_weights[:, None]
            grad_w = diff.T @ x_scaled + (1.0 / c_value) * w
            grad_b = diff.sum(axis=0)
            return float(total_loss), np.concatenate([grad_w.ravel(), grad_b])

        init = np.zeros(n_classes * n_features + n_classes, dtype=float)
        res = minimize(loss_and_grad, init, jac=True, method="L-BFGS-B", options={"maxiter": 1000})
        w_opt = res.x[: n_classes * n_features].reshape(n_classes, n_features)
        b_opt = res.x[n_classes * n_features :]
        return LinearModelParams(mean=mean, scale=scale, weights=w_opt, bias=b_opt)


def predict_proba(params: LinearModelParams, X: np.ndarray) -> np.ndarray:
    x_scaled = (X - params.mean) / params.scale
    logits = x_scaled @ params.weights.T + params.bias
    return softmax(logits)


def macro_f1_and_per_class(
    y_true: list[str],
    y_pred: list[str],
    labels: list[str],
) -> tuple[float, dict[str, dict[str, float]]]:
    per_class: dict[str, dict[str, float]] = {}
    f1_scores: list[float] = []
    for label in labels:
        tp = sum(1 for t, p in zip(y_true, y_pred) if t == label and p == label)
        fp = sum(1 for t, p in zip(y_true, y_pred) if t != label and p == label)
        fn = sum(1 for t, p in zip(y_true, y_pred) if t == label and p != label)
        prec = tp / (tp + fp) if (tp + fp) > 0 else 0.0
        rec = tp / (tp + fn) if (tp + fn) > 0 else 0.0
        f1 = (2 * prec * rec / (prec + rec)) if (prec + rec) > 0 else 0.0
        support = sum(1 for t in y_true if t == label)
        per_class[label] = {"precision": prec, "recall": rec, "f1": f1, "support": support}
        f1_scores.append(f1)
    return float(np.mean(f1_scores)), per_class


def confusion_matrix_array(y_true: list[str], y_pred: list[str], labels: list[str]) -> np.ndarray:
    idx_map = {lbl: i for i, lbl in enumerate(labels)}
    cm = np.zeros((len(labels), len(labels)), dtype=int)
    for t, p in zip(y_true, y_pred):
        if t in idx_map and p in idx_map:
            cm[idx_map[t], idx_map[p]] += 1
    return cm


def balanced_accuracy_binary(y_true: list[str], y_pred: list[str], pos: str, neg: str) -> float:
    pos_mask = [i for i, t in enumerate(y_true) if t == pos]
    neg_mask = [i for i, t in enumerate(y_true) if t == neg]
    tpr = sum(1 for i in pos_mask if y_pred[i] == pos) / max(len(pos_mask), 1)
    tnr = sum(1 for i in neg_mask if y_pred[i] == neg) / max(len(neg_mask), 1)
    return 0.5 * (tpr + tnr)


def run_loso_cv(
    df_train: pd.DataFrame,
    c_value: float,
    feature_cols: list[str] = FEATURE_COLS,
) -> tuple[np.ndarray, np.ndarray]:
    """Run Leave-One-Subject-Out CV and return out-of-fold probabilities and predicted indices."""
    X = df_train[feature_cols].to_numpy(dtype=float)
    y_idx = np.array([CLASSES.index(lbl) for lbl in df_train["canonical_label"]], dtype=int)
    groups = df_train["subject_id"].to_numpy()

    oof_probs = np.zeros((len(df_train), len(CLASSES)), dtype=float)
    for subject in np.unique(groups):
        val_mask = groups == subject
        train_mask = ~val_mask
        params = fit_multinomial_lr(X[train_mask], y_idx[train_mask], c_value)
        oof_probs[val_mask] = predict_proba(params, X[val_mask])

    oof_pred = np.argmax(oof_probs, axis=1)
    return oof_probs, oof_pred


def plot_confusion_matrix(
    cm: np.ndarray,
    labels: list[str],
    out_path: Path,
    title: str,
) -> None:
    fig, ax = plt.subplots(figsize=(5.5, 4.5))
    im = ax.imshow(cm, cmap="Blues")
    ax.figure.colorbar(im, ax=ax)
    ax.set_xticks(range(len(labels)), labels=labels, rotation=20, ha="right")
    ax.set_yticks(range(len(labels)), labels=labels)
    ax.set_xlabel("Predicted")
    ax.set_ylabel("True")
    ax.set_title(title)

    thresh = cm.max() / 2.0 if cm.size > 0 else 0
    for i in range(cm.shape[0]):
        for j in range(cm.shape[1]):
            ax.text(
                j,
                i,
                str(cm[i, j]),
                ha="center",
                va="center",
                color="white" if cm[i, j] > thresh else "black",
                fontweight="bold",
            )
    fig.tight_layout()
    out_path.parent.mkdir(parents=True, exist_ok=True)
    fig.savefig(out_path, dpi=150)
    plt.close(fig)


def plot_confidence_sweep(sweep_df: pd.DataFrame, out_path: Path, title: str) -> None:
    fig, ax1 = plt.subplots(figsize=(6.0, 4.0))
    ax1.plot(sweep_df["threshold"], sweep_df["coverage_pct"], marker="o", label="Coverage (%)")
    ax1.plot(sweep_df["threshold"], sweep_df["accuracy_pct"], marker="s", label="Accuracy on accepted (%)")
    ax1.axhline(95.0, linestyle="--", color="gray", label="95% accuracy target")
    ax1.set_xlabel("MIN_CONFIDENCE threshold")
    ax1.set_ylabel("Percentage (%)")
    ax1.set_ylim(0, 105)
    ax1.set_title(title)
    ax1.grid(alpha=0.3)
    ax1.legend()
    fig.tight_layout()
    out_path.parent.mkdir(parents=True, exist_ok=True)
    fig.savefig(out_path, dpi=150)
    plt.close(fig)


def evaluate_all(
    data_dir: Path,
    out_dir: Path,
    report_md: Path,
    model_out: Path,
    parity_out: Path,
    synthetic: bool,
    trained_side_sign: int | None = None,
) -> None:
    df = load_dataset(data_dir, legacy_side_sign=trained_side_sign)
    summary = build_summary(df)
    print_report(df, summary)

    # Use all 15 features (f1..f15) when appended columns are populated; otherwise keep legacy f1..f12.
    has_appended_features = not df[APPENDED_FEATURE_COLS].isna().all(axis=None)
    active_feature_cols = FEATURE_COLS if has_appended_features else FEATURE_COLS_12

    # Include OK + LOW_CONFIDENCE rows that have extracted features.
    # Exclude ONLY NO_PERSON, LOW_VISIBILITY, TOO_SMALL (or rows missing features).
    has_features = ~df[active_feature_cols].isna().any(axis=1)
    is_main_label = df["label"].isin(RAW_TO_CANONICAL.keys())
    excluded_qualities = {"NO_PERSON", "LOW_VISIBILITY", "TOO_SMALL"}
    kept_qualities = {"OK", "LOW_CONFIDENCE"}

    df_main = df[is_main_label].copy()
    keep_mask = is_main_label & df["quality"].isin(kept_qualities) & has_features
    df_train = df[keep_mask].copy()
    df_train["canonical_label"] = df_train["label"].map(RAW_TO_CANONICAL)

    # Account for every row so model.md reports transparent inclusion/exclusion counts.
    n_kept_ok = int((df_train["quality"] == "OK").sum())
    n_kept_low_conf = int((df_train["quality"] == "LOW_CONFIDENCE").sum())
    n_excl_no_person = int((df_main["quality"] == "NO_PERSON").sum())
    n_excl_low_vis = int((df_main["quality"] == "LOW_VISIBILITY").sum())
    n_excl_too_small = int((df_main["quality"] == "TOO_SMALL").sum())
    n_excl_missing_feat = int((df_main["quality"].isin(kept_qualities) & ~has_features[is_main_label]).sum())
    aside_counts = df[~is_main_label]["label"].value_counts().to_dict()

    # Validate side_sign consistency across all training rows.
    unique_signs = sorted(int(v) for v in df_train["side_sign"].dropna().unique())
    if not unique_signs:
        raise SystemExit("ERROR: No side_sign values found in training rows.")
    if len(unique_signs) > 1:
        session_breakdown = (
            df_train.groupby(["session_id", "source_file", "side_sign"], dropna=False)
            .size()
            .reset_index(name="rows")
            .to_string(index=False)
        )
        raise SystemExit(
            f"ERROR: Training rows mix different side_sign values ({unique_signs}). "
            f"Cannot train one consistent model on mixed camera mounting sides:\n{session_breakdown}"
        )
    resolved_side_sign = unique_signs[0]
    if trained_side_sign is not None and not df_train["camera_setup_legacy"].any() and trained_side_sign != resolved_side_sign:
        raise SystemExit(
            f"ERROR: --trained-side-sign={trained_side_sign} conflicts with recorded CSV side_sign={resolved_side_sign}."
        )

    n_subjects = df_train["subject_id"].nunique()
    if n_subjects < 2:
        raise SystemExit(f"Need at least 2 subjects for LOSO CV; found {n_subjects}.")

    # Step (c): choose C from {0.1, 1.0, 10.0} by mean LOSO macro-F1 on the same folds.
    c_results = []
    best_c = C_GRID[0]
    best_macro_f1 = -1.0
    best_oof_probs = None
    best_oof_pred = None
    y_true = df_train["canonical_label"].tolist()

    for c_val in C_GRID:
        oof_probs, oof_pred = run_loso_cv(df_train, c_val, active_feature_cols)
        y_pred_labels = [CLASSES[i] for i in oof_pred]
        macro_f1, _ = macro_f1_and_per_class(y_true, y_pred_labels, CLASSES)
        c_results.append((c_val, macro_f1))
        if macro_f1 > best_macro_f1:
            best_macro_f1 = macro_f1
            best_c = c_val
            best_oof_probs = oof_probs
            best_oof_pred = oof_pred

    assert best_oof_probs is not None and best_oof_pred is not None
    df_train["lr_pred"] = [CLASSES[i] for i in best_oof_pred]
    df_train["lr_conf"] = best_oof_probs.max(axis=1)
    p_left = best_oof_probs[:, CLASSES.index("LEFT_SIDE")]
    p_right = best_oof_probs[:, CLASSES.index("RIGHT_SIDE")]
    df_train["lr_side_guess"] = np.where(p_left >= p_right, "LEFT_SIDE", "RIGHT_SIDE")

    # For rules baseline, LOW_CONFIDENCE rows count as UNCLEAR (wrong).
    df_train["rule_eval_posture"] = np.where(
        df_train["quality"] == "LOW_CONFIDENCE",
        "UNCLEAR",
        df_train["rule_posture"],
    )
    rule_preds = df_train["rule_eval_posture"].tolist()
    lr_preds = df_train["lr_pred"].tolist()

    lr_3_f1, lr_per_class = macro_f1_and_per_class(y_true, lr_preds, CLASSES)
    rule_3_f1, _ = macro_f1_and_per_class(y_true, rule_preds, CLASSES)
    lr_3_acc = float(np.mean([t == p for t, p in zip(y_true, lr_preds)]))
    rule_3_acc = float(np.mean([t == p for t, p in zip(y_true, rule_preds)]))

    # 2-class SUPINE vs SIDE view (UNCLEAR stays UNCLEAR so LOW_CONFIDENCE counts wrong).
    def to_two_class(lbl: str) -> str:
        if lbl == "SUPINE":
            return "SUPINE"
        if lbl in ("LEFT_SIDE", "RIGHT_SIDE", "SIDE"):
            return "SIDE"
        return "UNCLEAR"

    y_true_2 = [to_two_class(t) for t in y_true]
    lr_2 = [to_two_class(p) for p in lr_preds]
    rule_2 = [to_two_class(p) for p in rule_preds]
    lr_2_f1, _ = macro_f1_and_per_class(y_true_2, lr_2, ["SUPINE", "SIDE"])
    rule_2_f1, _ = macro_f1_and_per_class(y_true_2, rule_2, ["SUPINE", "SIDE"])
    lr_2_acc = float(np.mean([t == p for t, p in zip(y_true_2, lr_2)]))
    rule_2_acc = float(np.mean([t == p for t, p in zip(y_true_2, rule_2)]))

    # Clip-level majority vote per clip_id (both 3-class and 2-class).
    clip_rows = []
    for _, clip_df in df_train.groupby("clip_id"):
        true_lbl = clip_df["canonical_label"].mode().iloc[0]
        lr_vote = clip_df["lr_pred"].mode().iloc[0]
        rule_vote = clip_df["rule_eval_posture"].mode().iloc[0]
        clip_rows.append((true_lbl, lr_vote, rule_vote))
    clip_true = [r[0] for r in clip_rows]
    clip_lr = [r[1] for r in clip_rows]
    clip_rule = [r[2] for r in clip_rows]
    clip_lr_3_f1, _ = macro_f1_and_per_class(clip_true, clip_lr, CLASSES)
    clip_rule_3_f1, _ = macro_f1_and_per_class(clip_true, clip_rule, CLASSES)
    clip_lr_3_acc = float(np.mean([t == p for t, p in zip(clip_true, clip_lr)]))
    clip_rule_3_acc = float(np.mean([t == p for t, p in zip(clip_true, clip_rule)]))

    clip_true_2 = [to_two_class(t) for t in clip_true]
    clip_lr_2 = [to_two_class(p) for p in clip_lr]
    clip_rule_2 = [to_two_class(p) for p in clip_rule]
    clip_lr_2_f1, _ = macro_f1_and_per_class(clip_true_2, clip_lr_2, ["SUPINE", "SIDE"])
    clip_rule_2_f1, _ = macro_f1_and_per_class(clip_true_2, clip_rule_2, ["SUPINE", "SIDE"])
    clip_lr_2_acc = float(np.mean([t == p for t, p in zip(clip_true_2, clip_lr_2)]))
    clip_rule_2_acc = float(np.mean([t == p for t, p in zip(clip_true_2, clip_rule_2)]))

    # LEFT vs RIGHT balanced accuracy of the LR side guess (always reported for caregiver suggestion).
    lr_side_mask = df_train["canonical_label"].isin(["LEFT_SIDE", "RIGHT_SIDE"])
    side_true = df_train.loc[lr_side_mask, "canonical_label"].tolist()
    side_lr_guess = df_train.loc[lr_side_mask, "lr_side_guess"].tolist()
    lr_bal_acc = balanced_accuracy_binary(side_true, side_lr_guess, "LEFT_SIDE", "RIGHT_SIDE")
    report_left_right = bool(lr_bal_acc >= 0.85)

    # Rules report left/right only if recorded with left/right enabled (no SIDE outputs).
    rules_reported_lr = (
        "SIDE" not in set(df_train["rule_posture"])
        and bool(df_train["rule_posture"].isin(["LEFT_SIDE", "RIGHT_SIDE"]).any())
    )
    rule_bal_acc = (
        balanced_accuracy_binary(
            side_true,
            df_train.loc[lr_side_mask, "rule_eval_posture"].tolist(),
            "LEFT_SIDE",
            "RIGHT_SIDE",
        )
        if rules_reported_lr
        else None
    )

    # Fair like-for-like comparison written to ModelPolicy evaluation block.
    use_three_class = bool(rules_reported_lr and report_left_right)
    comparison = "3class" if use_three_class else "2class"
    fair_lr_macro_f1 = lr_3_f1 if use_three_class else lr_2_f1
    fair_rule_macro_f1 = rule_3_f1 if use_three_class else rule_2_f1

    # Light & cover breakdown evaluated on the fair comparison target.
    df_train["eval_true"] = df_train["canonical_label"] if use_three_class else df_train["canonical_label"].map(to_two_class)
    df_train["eval_lr"] = df_train["lr_pred"] if use_three_class else df_train["lr_pred"].map(to_two_class)
    df_train["eval_rule"] = df_train["rule_eval_posture"] if use_three_class else df_train["rule_eval_posture"].map(to_two_class)
    condition_rows = []
    for col, values in [("light", ["NORMAL", "DIM"]), ("cover", ["NONE", "SHEET"])]:
        for val in values:
            sub = df_train[df_train[col] == val]
            if len(sub) == 0:
                continue
            lr_sub_acc = float(np.mean(sub["eval_true"] == sub["eval_lr"]))
            rule_sub_acc = float(np.mean(sub["eval_true"] == sub["eval_rule"]))
            condition_rows.append((f"{col}={val}", len(sub), lr_sub_acc, rule_sub_acc))

    # Step (e): Gate evaluation on aside rows.
    blanket_rows = df[is_main_label & (df["cover"] == "BLANKET")]
    unclear_set_rows = df[df["label"] == "UNCLEAR_SET"]
    clean_candidate_rows = df[is_main_label & df["cover"].isin(["NONE", "SHEET"]) & has_features]
    empty_bed_rows = df[df["label"] == "EMPTY_BED"]

    blanket_unclear_pct = 100.0 * (blanket_rows["rule_posture"] == "UNCLEAR").mean() if len(blanket_rows) else 0.0
    unclear_set_pct = 100.0 * (unclear_set_rows["rule_posture"] == "UNCLEAR").mean() if len(unclear_set_rows) else 0.0
    false_unclear_pct = 100.0 * (clean_candidate_rows["quality"] != "OK").mean() if len(clean_candidate_rows) else 0.0
    empty_no_person_pct = 100.0 * (empty_bed_rows["rule_posture"] == "NO_PERSON").mean() if len(empty_bed_rows) else 0.0

    # Step (f): Threshold tuning.
    sweep_rows = []
    for thresh in np.round(np.arange(0.50, 0.96, 0.05), 2):
        accepted = df_train["lr_conf"] >= thresh
        cov = 100.0 * accepted.mean()
        acc = 100.0 * (df_train.loc[accepted, "canonical_label"] == df_train.loc[accepted, "lr_pred"]).mean() if accepted.any() else 0.0
        sweep_rows.append({"threshold": float(thresh), "coverage_pct": round(cov, 1), "accuracy_pct": round(acc, 1)})
    sweep_df = pd.DataFrame(sweep_rows)
    qualifying = sweep_df[sweep_df["accuracy_pct"] >= 95.0]
    recommended_min_conf = float(qualifying["threshold"].iloc[0]) if len(qualifying) > 0 else float(sweep_df.sort_values("accuracy_pct", ascending=False)["threshold"].iloc[0])

    # SUPINE_SHOULDER_WIDTH sweep for RuleClassifier v0 (2-class f1 >= thresh).
    best_sh_thresh = 0.50
    best_sh_f1 = -1.0
    sh_sweep = []
    for th in np.round(np.arange(0.30, 0.76, 0.05), 2):
        pred_2 = ["SUPINE" if v >= th else "SIDE" for v in df_train["f1"]]
        f1_2, _ = macro_f1_and_per_class(y_true_2, pred_2, ["SUPINE", "SIDE"])
        acc_2 = float(np.mean([t == p for t, p in zip(y_true_2, pred_2)]))
        sh_sweep.append((float(th), acc_2, f1_2))
        if f1_2 > best_sh_f1:
            best_sh_f1 = f1_2
            best_sh_thresh = float(th)

    # MIN_CORE_VIS sweep vs blanket detection & clean false-unclear rate.
    vis_sweep = []
    best_vis_thresh = 0.50
    best_vis_score = -1.0
    for th in np.round(np.arange(0.30, 0.81, 0.05), 2):
        b_catch = float((blanket_rows["f10"] < th).mean()) if len(blanket_rows) else 0.0
        c_false = float((clean_candidate_rows["f10"] < th).mean()) if len(clean_candidate_rows) else 0.0
        score = b_catch - 2.0 * c_false
        vis_sweep.append((float(th), 100.0 * b_catch, 100.0 * c_false))
        if score > best_vis_score:
            best_vis_score = score
            best_vis_thresh = float(th)

    # Plots
    cm = confusion_matrix_array(y_true, lr_preds, CLASSES)
    title_prefix = "SYNTHETIC TEST ONLY — " if synthetic else ""
    out_dir.mkdir(parents=True, exist_ok=True)
    cm_path = out_dir / "confusion_matrix.png"
    conf_path = out_dir / "confidence_sweep.png"
    plot_confusion_matrix(cm, CLASSES, cm_path, f"{title_prefix}LOSO Confusion Matrix (LR v1)")
    plot_confidence_sweep(sweep_df, conf_path, f"{title_prefix}Confidence Threshold Sweep (LOSO)")

    # Step (g): Fit final model on ALL training rows with chosen C and export JSON.
    X_all = df_train[active_feature_cols].to_numpy(dtype=float)
    y_all = np.array([CLASSES.index(lbl) for lbl in df_train["canonical_label"]], dtype=int)
    final_params = fit_multinomial_lr(X_all, y_all, best_c)

    preferred_model = "lr_v1" if fair_lr_macro_f1 >= fair_rule_macro_f1 else "rules_v0"
    model_payload = {
        "version": "lr_v1",
        "synthetic": bool(synthetic),
        "classes": CLASSES,
        "feature_names": active_feature_cols,
        "mean": [round(float(v), 8) for v in final_params.mean],
        "scale": [round(float(v), 8) for v in final_params.scale],
        "weights": [[round(float(w), 8) for w in row] for row in final_params.weights],
        "bias": [round(float(b), 8) for b in final_params.bias],
        "trained_side_sign": int(resolved_side_sign),
        "report_left_right": report_left_right,
        "min_confidence": recommended_min_conf,
        "preferred_model": preferred_model,
        "trained_on": {
            "n_subjects": int(n_subjects),
            "n_rows": int(len(df_train)),
            "date": date.today().isoformat(),
        },
        "evaluation": {
            "method": "LOSO",
            "comparison": comparison,
            "n_subjects": int(n_subjects),
            "n_rows": int(len(df_train)),
            "lr_macro_f1": round(float(fair_lr_macro_f1), 6),
            "rules_macro_f1": round(float(fair_rule_macro_f1), 6),
            "lr_balanced_acc_lr": round(float(lr_bal_acc), 6),
            "report_left_right": bool(report_left_right),
            "synthetic": bool(synthetic),
            "model_version": "lr_v1",
        },
    }
    model_out.parent.mkdir(parents=True, exist_ok=True)
    model_out.write_text(json.dumps(model_payload, indent=2) + "\n", encoding="utf-8")

    # Step (h): Export 200 parity cases from final Python model.
    rng = np.random.default_rng(seed=2026)
    sample_indices = rng.choice(len(X_all), size=200, replace=(len(X_all) < 200))
    X_parity = X_all[sample_indices]
    p_parity = predict_proba(final_params, X_parity)
    parity_df = pd.DataFrame(X_parity, columns=active_feature_cols)
    for idx, cls_name in enumerate(CLASSES):
        parity_df[f"p_{cls_name}"] = p_parity[:, idx]
    parity_out.parent.mkdir(parents=True, exist_ok=True)
    parity_df.to_csv(parity_out, index=False, float_format="%.8f")

    # Step (i): Write report Markdown.
    rel_cm = _rel_link(report_md.parent, cm_path)
    rel_conf = _rel_link(report_md.parent, conf_path)
    rule_bal_str = f"{rule_bal_acc:.3f}" if rule_bal_acc is not None else "n/a (rules output SIDE)"
    comparison_desc = (
        "3-class (`SUPINE` vs `LEFT_SIDE` vs `RIGHT_SIDE`)"
        if comparison == "3class"
        else "2-class (`SUPINE` vs `SIDE`)"
    )
    comparison_why = (
        "Both RuleClassifier v0 and LR v1 reported left/right reliably (`report_left_right = true`)."
        if comparison == "3class"
        else (
            "RuleClassifier v0 output `SIDE` (left/right off) in recorded CSVs."
            if not rules_reported_lr
            else "LR left/right balanced accuracy was below 0.85 (`report_left_right = false`)."
        )
    )
    aside_summary = ", ".join(f"`{k}`: {v}" for k, v in sorted(aside_counts.items())) or "none"
    lines = [
        f"# {'SYNTHETIC TEST REPORT (NOT REAL DATA) — ' if synthetic else ''}Posture Model Evaluation",
        "",
        f"> **Evaluation method:** Subject-held-out Leave-One-Subject-Out (LOSO) cross-validation across {n_subjects} subjects ({len(df_train)} `SUPINE`/`LEFT`/`RIGHT` frames, `trained_side_sign = {resolved_side_sign}`).",
        f"> **Fair comparison used (`ModelPolicy`):** {comparison_desc} — {comparison_why} `lr_macro_f1 = {fair_lr_macro_f1:.3f}` vs `rules_macro_f1 = {fair_rule_macro_f1:.3f}`.",
        "> **Hyperparameter note:** Regularization `C` was selected from `{0.1, 1.0, 10.0}` using mean LOSO macro-F1 **on the same folds** (metrics may be slightly optimistic).",
        "",
        "## Dataset Accounting (Kept vs Excluded Rows)",
        "",
        "| Category | Rows | Notes |",
        "| --- | --- | --- |",
        f"| Total CSV rows loaded | {len(df)} | All subjects & conditions |",
        f"| Kept for training/eval: `quality=OK` | {n_kept_ok} | Features present |",
        f"| Kept for training/eval: `quality=LOW_CONFIDENCE` | {n_kept_low_conf} | Kept with features; Rules v0 baseline counts these as `UNCLEAR` (wrong) |",
        f"| **Total kept for LOSO training/eval** | **{len(df_train)}** | `OK` + `LOW_CONFIDENCE` |",
        f"| Excluded main-label (`NO_PERSON`) | {n_excl_no_person} | No person picked in bed ROI |",
        f"| Excluded main-label (`LOW_VISIBILITY`) | {n_excl_low_vis} | Core visibility below threshold |",
        f"| Excluded main-label (`TOO_SMALL`) | {n_excl_too_small} | Torso too small |",
        f"| Excluded main-label (missing features) | {n_excl_missing_feat} | Incomplete feature vector |",
        f"| Excluded aside labels (for gate checks only) | {sum(aside_counts.values())} | {aside_summary} |",
        "",
        "## Hyperparameter Selection (`C`)",
        "",
        "| C | LOSO 3-Class Macro-F1 |",
        "| --- | --- |",
        *[f"| {c_val} | {f1:.3f} |" for c_val, f1 in c_results],
        "",
        f"Chosen `C = {best_c}` (selected on the same LOSO folds).",
        "",
        "## Subject-Held-Out Comparison: LR v1 vs RuleClassifier v0",
        "",
        f"Fair comparison exported to `ModelPolicy`: **{comparison_desc}** (`{comparison}`).",
        "",
        "| Metric | LR v1 (LOSO) | RuleClassifier v0 |",
        "| --- | --- | --- |",
        f"| Frame-level 2-Class (`SUPINE` vs `SIDE`) Accuracy | {lr_2_acc:.3f} | {rule_2_acc:.3f} |",
        f"| Frame-level 2-Class (`SUPINE` vs `SIDE`) Macro-F1 | {lr_2_f1:.3f} | {rule_2_f1:.3f} |",
        f"| Frame-level 3-Class Accuracy | {lr_3_acc:.3f} | {rule_3_acc:.3f} |",
        f"| Frame-level 3-Class Macro-F1 | {lr_3_f1:.3f} | {rule_3_f1:.3f} |",
        f"| Clip-level Majority-Vote 2-Class Accuracy | {clip_lr_2_acc:.3f} | {clip_rule_2_acc:.3f} |",
        f"| Clip-level Majority-Vote 2-Class Macro-F1 | {clip_lr_2_f1:.3f} | {clip_rule_2_f1:.3f} |",
        f"| Clip-level Majority-Vote 3-Class Accuracy | {clip_lr_3_acc:.3f} | {clip_rule_3_acc:.3f} |",
        f"| Clip-level Majority-Vote 3-Class Macro-F1 | {clip_lr_3_f1:.3f} | {clip_rule_3_f1:.3f} |",
        f"| `LEFT_SIDE` vs `RIGHT_SIDE` Balanced Acc (LR side guess) | {lr_bal_acc:.3f} | {rule_bal_str} |",
        "",
        f"**LR side-guess quality (caregiver suggestion, always reported):** balanced accuracy `{lr_bal_acc:.3f}` (`report_left_right = {str(report_left_right).lower()}`, gate threshold `0.85`).",
        f"**Preferred model (`{comparison}` fair macro-F1):** `{preferred_model}`.",
        "",
        "### Per-Class Precision & Recall (LR v1, LOSO)",
        "",
        "| Class | Precision | Recall | F1 | Support |",
        "| --- | --- | --- | --- | --- |",
        *[
            f"| {lbl} | {lr_per_class[lbl]['precision']:.3f} | {lr_per_class[lbl]['recall']:.3f} | {lr_per_class[lbl]['f1']:.3f} | {int(lr_per_class[lbl]['support'])} |"
            for lbl in CLASSES
        ],
        "",
        f"![LOSO Confusion Matrix]({rel_cm})",
        "",
        f"### Accuracy by Lighting and Cover ({comparison})",
        "",
        f"| Condition | Rows | LR v1 Acc ({comparison}) | RuleClassifier v0 Acc ({comparison}) |",
        "| --- | --- | --- | --- |",
        *[f"| {cond} | {cnt} | {la:.3f} | {ra:.3f} |" for cond, cnt, la, ra in condition_rows],
        "",
        "## Quality Gate Evaluation (Aside Rows)",
        "",
        "| Check | Rows | Rate (%) |",
        "| --- | --- | --- |",
        f"| `BLANKET` marked `UNCLEAR` | {len(blanket_rows)} | {blanket_unclear_pct:.1f}% |",
        f"| `UNCLEAR_SET` marked `UNCLEAR` | {len(unclear_set_rows)} | {unclear_set_pct:.1f}% |",
        f"| Clean `NONE`/`SHEET` wrongly gated (false-unclear) | {len(clean_candidate_rows)} | {false_unclear_pct:.1f}% |",
        f"| `EMPTY_BED` marked `NO_PERSON` | {len(empty_bed_rows)} | {empty_no_person_pct:.1f}% |",
        "",
        "## Threshold Tuning (LOSO)",
        "",
        "### `MIN_CONFIDENCE` Sweep",
        "",
        "| Threshold | Coverage (%) | Accepted Accuracy (%) |",
        "| --- | --- | --- |",
        *[f"| {r['threshold']:.2f} | {r['coverage_pct']:.1f}% | {r['accuracy_pct']:.1f}% |" for _, r in sweep_df.iterrows()],
        "",
        f"Recommended `MIN_CONFIDENCE = {recommended_min_conf:.2f}`.",
        "",
        f"![Confidence Sweep]({rel_conf})",
        "",
        "### `SUPINE_SHOULDER_WIDTH` Sweep (RuleClassifier v0, 2-class)",
        "",
        "| Threshold (`f1`) | 2-Class Acc | 2-Class Macro-F1 |",
        "| --- | --- | --- |",
        *[f"| {th:.2f} | {acc:.3f} | {f1:.3f} |" for th, acc, f1 in sh_sweep],
        "",
        f"Best `SUPINE_SHOULDER_WIDTH = {best_sh_thresh:.2f}` (macro-F1 `{best_sh_f1:.3f}`).",
        "",
        "### `MIN_CORE_VIS` Sweep (`f10`)",
        "",
        "| Threshold (`f10`) | `BLANKET` Caught (%) | Clean False-Unclear (%) |",
        "| --- | --- | --- |",
        *[f"| {th:.2f} | {bc:.1f}% | {cf:.1f}% |" for th, bc, cf in vis_sweep],
        "",
        f"Recommended `MIN_CORE_VIS = {best_vis_thresh:.2f}`.",
        "",
        "## Limitations & Failures Observed",
        "",
        "- **Synthetic vs real check:** "
        + ("This report was generated on **SYNTHETIC** fixture data strictly to verify the pipeline code; do not cite these numbers for clinical or product claims."
           if synthetic else "Trained on real volunteer sessions; generalizability beyond the recorded bed geometry, camera height, and volunteer group is unverified."),
        "- **Blanket occlusion:** Heavy blankets reduce core landmark visibility and degrade shoulder-width cues, triggering `UNCLEAR` rather than risking a false turn.",
        "- **Transition frames:** Frames captured mid-turn (`TRANSITION`) are excluded from static posture training and handled via temporal debouncing at runtime.",
        "",
    ]

    report_md.parent.mkdir(parents=True, exist_ok=True)
    report_md.write_text("\n".join(lines), encoding="utf-8")
    print(f"Wrote model JSON to {model_out}")
    print(f"Wrote parity CSV to {parity_out}")
    print(f"Wrote report to {report_md}")


def _rel_link(from_dir: Path, target: Path) -> str:
    try:
        return target.relative_to(from_dir).as_posix()
    except ValueError:
        return target.name


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="Train and evaluate Karvat LR posture model.")
    parser.add_argument("--data-dir", type=Path, default=Path("ml/data"))
    parser.add_argument("--out-dir", type=Path, default=Path("docs/results"))
    parser.add_argument("--report-md", type=Path, default=Path("docs/results/model.md"))
    parser.add_argument("--model-out", type=Path, default=Path("app/src/main/assets/posture_lr.json"))
    parser.add_argument("--parity-out", type=Path, default=Path("core/src/test/resources/parity_cases.csv"))
    parser.add_argument("--synthetic", action="store_true")
    parser.add_argument(
        "--trained-side-sign",
        type=int,
        default=None,
        choices=[1, -1],
        help="Optional explicit camera side_sign (+1 or -1), required only when loading legacy CSVs without camera setup columns.",
    )
    return parser.parse_args()


if __name__ == "__main__":
    args = parse_args()
    evaluate_all(
        data_dir=args.data_dir.resolve(),
        out_dir=args.out_dir.resolve(),
        report_md=args.report_md.resolve(),
        model_out=args.model_out.resolve(),
        parity_out=args.parity_out.resolve(),
        synthetic=args.synthetic,
        trained_side_sign=args.trained_side_sign,
    )
