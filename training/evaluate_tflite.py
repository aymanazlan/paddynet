"""Evaluate a PaddyNet .tflite model on a folder of labelled images, the same way the app does.

Folder layout (one subfolder per class, names below):
    outside_test/
        bacterial_leaf_blight/  blast/  brown_spot/  normal/

Usage (Colab or laptop):
    pip install ai-edge-litert pillow numpy scikit-learn matplotlib
    python evaluate_tflite.py --model paddynet_production.tflite --data outside_test --out results_v1

Writes to --out: predictions.csv, metrics.txt, confusion_matrix.png, confidence.png
"""
import argparse
import csv
import os

import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt
import numpy as np
from ai_edge_litert.interpreter import Interpreter
from PIL import Image, ImageOps
from sklearn.metrics import classification_report, confusion_matrix

# Same order as the app (alphabetical training folders).
CLASSES = ["bacterial_leaf_blight", "blast", "brown_spot", "normal"]
SHORT = ["BLB", "Blast", "Brown Spot", "Normal"]
MEAN = np.array([0.485, 0.456, 0.406], dtype=np.float32)
STD = np.array([0.229, 0.224, 0.225], dtype=np.float32)
BRIGHTNESS = 1.2  # third TTA view, as in PaddyClassifier.kt


def load(path):
    # Plain resize to 224x224, no centre crop (matches the app).
    im = ImageOps.exif_transpose(Image.open(path)).convert("RGB")
    return np.asarray(im.resize((224, 224), Image.BILINEAR), dtype=np.float32) / 255.0


def to_input(x):
    x = (x - MEAN) / STD
    return x.transpose(2, 0, 1)[None].astype(np.float32)  # NCHW


def softmax(z):
    e = np.exp(z - z.max())
    return e / e.sum()


def predict(it, x, tta):
    inp, out = it.get_input_details()[0]["index"], it.get_output_details()[0]["index"]
    views = [x, x[:, ::-1, :], np.minimum(1.0, x * BRIGHTNESS)] if tta else [x]
    probs = []
    for v in views:
        it.set_tensor(inp, to_input(v))
        it.invoke()
        probs.append(softmax(it.get_tensor(out)[0]))
    return np.mean(probs, axis=0)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--model", required=True)
    ap.add_argument("--data", required=True)
    ap.add_argument("--out", default="results")
    ap.add_argument("--no-tta", action="store_true", help="single view instead of the app's 3-view TTA")
    ap.add_argument("--threshold", type=float, default=0.70, help="below this the app would say 'not sure'")
    a = ap.parse_args()
    os.makedirs(a.out, exist_ok=True)

    it = Interpreter(model_path=a.model)
    it.allocate_tensors()

    y_true, y_pred, conf, rows = [], [], [], []
    for ci, c in enumerate(CLASSES):
        folder = os.path.join(a.data, c)
        if not os.path.isdir(folder):
            print(f"warning: missing folder {folder}")
            continue
        for f in sorted(os.listdir(folder)):
            if not f.lower().endswith((".jpg", ".jpeg", ".png", ".webp")):
                continue
            p = predict(it, load(os.path.join(folder, f)), not a.no_tta)
            k = int(p.argmax())
            y_true.append(ci); y_pred.append(k); conf.append(float(p[k]))
            rows.append([c, f, CLASSES[k], f"{p[k]:.4f}"] + [f"{v:.4f}" for v in p])

    y_true, y_pred, conf = np.array(y_true), np.array(y_pred), np.array(conf)
    with open(os.path.join(a.out, "predictions.csv"), "w", newline="") as fh:
        w = csv.writer(fh)
        w.writerow(["true", "file", "predicted", "confidence"] + [f"p_{c}" for c in CLASSES])
        w.writerows(rows)

    acc = (y_true == y_pred).mean()
    sure = conf >= a.threshold
    lines = [
        f"model: {a.model}",
        f"data: {a.data}  images: {len(y_true)}  TTA: {not a.no_tta}",
        f"accuracy: {acc:.2%}",
        "",
        classification_report(y_true, y_pred, labels=range(4), target_names=SHORT, digits=3, zero_division=0),
        f"threshold {a.threshold:.0%}: answered {sure.mean():.1%} of images, "
        f"accuracy on answered {((y_true == y_pred) & sure).sum() / max(sure.sum(), 1):.2%}, "
        f"wrong answers above threshold {((y_true != y_pred) & sure).sum()}",
        f"mean confidence when right {conf[y_true == y_pred].mean() if (y_true == y_pred).any() else 0:.1%}, "
        f"when wrong {conf[y_true != y_pred].mean() if (y_true != y_pred).any() else 0:.1%}",
    ]
    text = "\n".join(lines)
    print(text)
    open(os.path.join(a.out, "metrics.txt"), "w").write(text + "\n")

    cm = confusion_matrix(y_true, y_pred, labels=range(4))
    fig, ax = plt.subplots(figsize=(5, 4.5))
    ax.imshow(cm, cmap="Greens")
    ax.set_xticks(range(4), SHORT, rotation=30); ax.set_yticks(range(4), SHORT)
    ax.set_xlabel("Predicted"); ax.set_ylabel("True")
    for i in range(4):
        for j in range(4):
            ax.text(j, i, cm[i, j], ha="center", va="center", color="white" if cm[i, j] > cm.max() / 2 else "black")
    ax.set_title(f"Accuracy {acc:.2%} (n={len(y_true)})")
    fig.tight_layout(); fig.savefig(os.path.join(a.out, "confusion_matrix.png"), dpi=200)

    fig, ax = plt.subplots(figsize=(6, 3.5))
    bins = np.linspace(0.25, 1, 16)
    ax.hist(conf[y_true == y_pred], bins=bins, alpha=0.7, label="right")
    ax.hist(conf[y_true != y_pred], bins=bins, alpha=0.7, label="wrong")
    ax.axvline(a.threshold, color="k", ls="--", lw=1)
    ax.set_xlabel("Top confidence"); ax.set_ylabel("Images"); ax.legend()
    fig.tight_layout(); fig.savefig(os.path.join(a.out, "confidence.png"), dpi=200)


if __name__ == "__main__":
    main()
