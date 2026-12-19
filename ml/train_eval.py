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

from check_dataset import FEATURE_COLS, load_dataset, build_summary, print_report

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


def run_loso_cv(df_train: pd.DataFrame, c_value: float) -> tuple[np.ndarray, np.ndarray]:
    """Run Leave-One-Subject-Out CV and return out-of-fold probabilities and predicted indices."""
    X = df_train[FEATURE_COLS].to_numpy(dtype=float)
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
    trained_side_sign: int,
) -> None:
    df = load_dataset(data_dir)
    summary = build_summary(df)
    print_report(df, summary)

    # Filter clean training rows vs aside rows for gate evaluation.
    has_features = ~df[FEATURE_COLS].isna().any(axis=1)
    is_main_label = df["label"].isin(RAW_TO_CANONICAL.keys())
    df_train = df[is_main_label & (df["quality"] == "OK") & has_features].copy()
    df_train["canonical_label"] = df_train["label"].map(RAW_TO_CANONICAL)

    n_subjects = df_train["subject_id"].nunique()
    if n_subjects < 2:
        raise SystemExit(f"Need at least 2 subjects for LOSO CV; found {n_subjects}.")

    # Step (c): choose C from {0.1, 1.0, 10.0} by mean LOSO macro-F1.
    c_results = []
    best_c = C_GRID[0]
    best_macro_f1 = -1.0
    best_oof_probs = None
    best_oof_pred = None
    y_true = df_train["canonical_label"].tolist()

    for c_val in C_GRID:
        oof_probs, oof_pred = run_loso_cv(df_train, c_val)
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

    # RuleClassifier v0 predictions on the same training rows.
    rule_preds = df_train["rule_posture"].tolist()
    lr_preds = df_train["lr_pred"].tolist()

    lr_macro_f1, lr_per_class = macro_f1_and_per_class(y_true, lr_preds, CLASSES)
    rule_macro_f1, rule_per_class = macro_f1_and_per_class(y_true, rule_preds, CLASSES)
    lr_acc = float(np.mean([t == p for t, p in zip(y_true, lr_preds)]))
    rule_acc = float(np.mean([t == p for t, p in zip(y_true, rule_preds)]))

    # Clip-level majority vote per clip_id.
    clip_rows = []
    for clip_id, clip_df in df_train.groupby("clip_id"):
        true_lbl = clip_df["canonical_label"].mode().iloc[0]
        lr_vote = clip_df["lr_pred"].mode().iloc[0]
        rule_vote = clip_df["rule_posture"].mode().iloc[0]
        clip_rows.append((true_lbl, lr_vote, rule_vote))
    clip_true = [r[0] for r in clip_rows]
    clip_lr = [r[1] for r in clip_rows]
    clip_rule = [r[2] for r in clip_rows]
    clip_lr_f1, _ = macro_f1_and_per_class(clip_true, clip_lr, CLASSES)
    clip_rule_f1, _ = macro_f1_and_per_class(clip_true, clip_rule, CLASSES)
    clip_lr_acc = float(np.mean([t == p for t, p in zip(clip_true, clip_lr)]))
    clip_rule_acc = float(np.mean([t == p for t, p in zip(clip_true, clip_rule)]))

    # 2-class SUPINE vs SIDE view.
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

    # LEFT vs RIGHT balanced accuracy -> reportLeftRight decision.
    lr_side_mask = df_train["canonical_label"].isin(["LEFT_SIDE", "RIGHT_SIDE"])
    side_true = df_train.loc[lr_side_mask, "canonical_label"].tolist()
    side_lr_pred = df_train.loc[lr_side_mask, "lr_pred"].tolist()
    side_rule_pred = df_train.loc[lr_side_mask, "rule_posture"].tolist()
    lr_bal_acc = balanced_accuracy_binary(side_true, side_lr_pred, "LEFT_SIDE", "RIGHT_SIDE")
    rule_bal_acc = balanced_accuracy_binary(side_true, side_rule_pred, "LEFT_SIDE", "RIGHT_SIDE")
    report_left_right = bool(lr_bal_acc >= 0.85)

    # Light & cover breakdown.
    condition_rows = []
    for col, values in [("light", ["NORMAL", "DIM"]), ("cover", ["NONE", "SHEET"])]:
        for val in values:
            sub = df_train[df_train[col] == val]
            if len(sub) == 0:
                continue
            lr_sub_acc = float(np.mean(sub["canonical_label"] == sub["lr_pred"]))
            rule_sub_acc = float(np.mean(sub["canonical_label"] == sub["rule_posture"]))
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
    X_all = df_train[FEATURE_COLS].to_numpy(dtype=float)
    y_all = np.array([CLASSES.index(lbl) for lbl in df_train["canonical_label"]], dtype=int)
    final_params = fit_multinomial_lr(X_all, y_all, best_c)

    preferred_model = "lr_v1" if lr_macro_f1 >= rule_macro_f1 else "rules_v0"
    model_payload = {
        "version": "lr_v1",
        "synthetic": bool(synthetic),
        "classes": CLASSES,
        "feature_names": FEATURE_COLS,
        "mean": [round(float(v), 8) for v in final_params.mean],
        "scale": [round(float(v), 8) for v in final_params.scale],
        "weights": [[round(float(w), 8) for w in row] for row in final_params.weights],
        "bias": [round(float(b), 8) for b in final_params.bias],
        "trained_side_sign": int(trained_side_sign),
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
            "n_subjects": int(n_subjects),
            "n_rows": int(len(df_train)),
            "lr_macro_f1": round(float(lr_macro_f1), 6),
            "rules_macro_f1": round(float(rule_macro_f1), 6),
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
    parity_df = pd.DataFrame(X_parity, columns=FEATURE_COLS)
    for idx, cls_name in enumerate(CLASSES):
        parity_df[f"p_{cls_name}"] = p_parity[:, idx]
    parity_out.parent.mkdir(parents=True, exist_ok=True)
    parity_df.to_csv(parity_out, index=False, float_format="%.8f")

    # Step (i): Write report Markdown.
    rel_cm = _rel_link(report_md.parent, cm_path)
    rel_conf = _rel_link(report_md.parent, conf_path)
    lines = [
        f"# {'SYNTHETIC TEST REPORT (NOT REAL DATA) — ' if synthetic else ''}Posture Model Evaluation",
        "",
        "> **Evaluation method:** Subject-held-out Leave-One-Subject-Out (LOSO) cross-validation across "
        f"{n_subjects} subjects ({len(df_train)} clean `SUPINE`/`LEFT`/`RIGHT` frames).",
        "> **Hyperparameter note:** Regularization `C` was selected from `{0.1, 1.0, 10.0}` using mean LOSO macro-F1 on the same folds (slightly optimistic).",
        "",
        "## Hyperparameter Selection (`C`)",
        "",
        "| C | LOSO Macro-F1 |",
        "| --- | --- |",
        *[f"| {c_val} | {f1:.3f} |" for c_val, f1 in c_results],
        "",
        f"Chosen `C = {best_c}`.",
        "",
        "## Subject-Held-Out Comparison: LR v1 vs RuleClassifier v0",
        "",
        "| Metric | LR v1 (LOSO) | RuleClassifier v0 |",
        "| --- | --- | --- |",
        f"| Frame-level Accuracy | {lr_acc:.3f} | {rule_acc:.3f} |",
        f"| Frame-level Macro-F1 | {lr_macro_f1:.3f} | {rule_macro_f1:.3f} |",
        f"| Clip-level Majority-Vote Accuracy | {clip_lr_acc:.3f} | {clip_rule_acc:.3f} |",
        f"| Clip-level Majority-Vote Macro-F1 | {clip_lr_f1:.3f} | {clip_rule_f1:.3f} |",
        f"| 2-Class (`SUPINE` vs `SIDE`) Macro-F1 | {lr_2_f1:.3f} | {rule_2_f1:.3f} |",
        f"| `LEFT_SIDE` vs `RIGHT_SIDE` Balanced Acc | {lr_bal_acc:.3f} | {rule_bal_acc:.3f} |",
        "",
        f"**Left/Right reliability decision:** `reportLeftRight = {str(report_left_right).lower()}` "
        f"(LR balanced accuracy `{lr_bal_acc:.3f}`, threshold `0.85`).",
        f"**Preferred model:** `{preferred_model}`.",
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
        "### Accuracy by Lighting and Cover",
        "",
        "| Condition | Rows | LR v1 Acc | RuleClassifier v0 Acc |",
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
    parser.add_argument("--trained-side-sign", type=int, default=1)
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
