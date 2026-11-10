"""PaddyNet v2 data preparation (run once in Colab, after mounting Google Drive).

What it builds, under ROOT/dataset/:
  paddynet-v2/{train,val,test}/<class>/   PaddyDoctor (your existing split, unchanged)
                                          + Sethy et al. close-ups, split 70/15/15 by photo group
                                          + Leaf & Crop (Daffodil) single leaves, raw photos only,
                                            split 70/15/15 by burst group
  outside_test/<class>/                   RiceLeafBD + BD5, N_OUTSIDE per class, never trained on
  prepare_report.txt                      counts per source, split and class

With --local (used by the training notebook), paddynet-v2 and outside_test are built on the
Colab disk (/content) instead of Drive. Same files, same split, no Drive sync wait.

Why "by photo group": Sethy et al. ships several augmented copies of each photo
(BLAST1_001 ... BLAST9_001 are the same leaf, shifted and zoomed). If copies of one
photo land in both train and test, the test score is inflated. So every copy of a
photo (same photo number) stays in the same split. The Leaf & Crop photos are not
augmented, but were often shot in quick bursts of the same leaf, so photos taken within
BURST_SECONDS of each other (from the timestamp in the file name) stay together too.
"""
import os
import random
import re
import sys
from datetime import datetime
import shutil
from collections import Counter, defaultdict

import numpy as np
from PIL import Image

ROOT = "/content/drive/My Drive/PaddyNet-Project"
PD_SPLIT = f"{ROOT}/dataset/paddynet-split"          # your current train/val/test
SETHY = f"{ROOT}/dataset/extra/sethy/Rice Leaf Disease Images/Rice Leaf Disease Images"
RLBD = f"{ROOT}/dataset/extra/riceleafbd/Original Images"
BD5 = f"{ROOT}/dataset/extra/sjkptpgv79/RiceLeafBD"
LEAFCROP = f"{ROOT}/dataset/extra/leafcrop/Rice Leaf and Crop Disease Detection Dataset"
OUT = f"{ROOT}/dataset/paddynet-v2"
OUTSIDE = f"{ROOT}/dataset/outside_test"
if "--local" in sys.argv:  # build on the Colab disk instead: no waiting for Drive to sync thousands of files
    OUT = "/content/paddynet-v2"
    OUTSIDE = "/content/outside_test"
N_OUTSIDE = 50          # outside test photos per class
SEED = 42
BURST_SECONDS = 5       # Leaf & Crop photos this close in time are treated as one photo group

CLASSES = ["bacterial_leaf_blight", "blast", "brown_spot", "normal"]
SETHY_MAP = {"Bacterialblight": "bacterial_leaf_blight", "Blast": "blast", "Brownspot": "brown_spot"}  # Tungro dropped
LEAFCROP_MAP = [  # raw photos only; the augmented folders, Tungro and "Rice" are not used
    (f"{LEAFCROP}/Bacterial Leaf Blight/orginal", "bacterial_leaf_blight"),
    (f"{LEAFCROP}/Rice Blast/orginal/Rice Blast", "blast"),
    (f"{LEAFCROP}/Healthy _leaf/orginal/leaf", "normal"),
]
OUTSIDE_MAP = [  # (folder, class). BD5 Narrow_Brown_Spot is a different disease, so it is not used.
    (f"{RLBD}/Bacterial Leaf Blight", "bacterial_leaf_blight"),
    (f"{BD5}/Blast", "blast"),
    (f"{RLBD}/Brown Spot", "brown_spot"),
    (f"{RLBD}/Healthy Leaf", "normal"),
    (f"{BD5}/Normal_Leaf", "normal"),
]
IMG_EXT = (".jpg", ".jpeg", ".png")


def images(folder):
    return sorted(f for f in os.listdir(folder) if f.lower().endswith(IMG_EXT))


def dhash(path, size=8):
    """64-bit difference hash: near-identical photos give near-identical hashes."""
    im = Image.open(path).convert("L").resize((size + 1, size), Image.BILINEAR)
    a = np.asarray(im, dtype=np.int16)
    return np.packbits((a[:, 1:] > a[:, :-1]).flatten())


def hamming(a, b):
    return int(np.unpackbits(a ^ b).sum())


def group_by_key(paths, keys):
    """Copies of one Sethy photo share its number (BLAST1_017 ... BLAST9_017), so they form one group."""
    out = defaultdict(list)
    for p, k in zip(paths, keys):
        out[k].append(p)
    return list(out.values())


def group_by_time(paths, gap=BURST_SECONDS):
    """Leaf & Crop names carry the shot time (20241114_143438.jpg, IMG_20241031_102517.jpg).
    Photos taken within `gap` seconds of the previous one are a burst of the same leaf."""
    def when(p):
        return datetime.strptime("".join(re.search(r"(\d{8})_(\d{6})", os.path.basename(p)).groups()), "%Y%m%d%H%M%S")
    groups = []
    last = None
    for t, p in sorted((when(p), p) for p in paths):
        if last is None or (t - last).total_seconds() > gap:
            groups.append([])
        groups[-1].append(p)
        last = t
    return groups


def split_groups(groups, rng):
    rng.shuffle(groups)
    n = len(groups)
    return {"train": groups[: int(0.70 * n)], "val": groups[int(0.70 * n): int(0.85 * n)], "test": groups[int(0.85 * n):]}


def pick_distinct(paths, rng, max_dist=8):
    """Shuffle, then keep a photo only if it is not near-identical to one already kept (drops burst shots).
    Compares against kept photos only, so similar-looking leaves do not chain into one big group."""
    paths = paths[:]
    rng.shuffle(paths)
    kept, hashes = [], []
    for p in paths:
        h = dhash(p)
        if all(hamming(h, k) > max_dist for k in hashes):
            kept.append(p)
            hashes.append(h)
    return kept


def copy(src, dst_dir, prefix):
    os.makedirs(dst_dir, exist_ok=True)
    shutil.copy2(src, os.path.join(dst_dir, prefix + os.path.basename(src)))


def main():
    rng = random.Random(SEED)
    report = Counter()

    for generated in (OUT, OUTSIDE):  # both folders are built only by this script, so rebuild them from scratch
        if os.path.exists(generated):
            print("Removing old", generated)
            shutil.rmtree(generated)

    # 1. PaddyDoctor: keep the existing split, so the old internal test stays comparable.
    for split in ["train", "val", "test"]:
        for c in CLASSES:
            src = f"{PD_SPLIT}/{split}/{c}"
            for f in images(src):
                copy(f"{src}/{f}", f"{OUT}/{split}/{c}", "pd_")
                report[("paddydoctor", split, c)] += 1

    # 2. Sethy et al.: group copies of the same photo, then split groups 70/15/15.
    for folder, c in SETHY_MAP.items():
        files = images(f"{SETHY}/{folder}")
        paths = [f"{SETHY}/{folder}/{f}" for f in files]
        keys = [re.search(r"(\d+)\.\w+$", f).group(1) for f in files]  # BLAST3_017.jpg -> "017"
        groups = group_by_key(paths, keys)
        n = len(groups)
        for split, gs in split_groups(groups, rng).items():
            for grp in gs:
                for p in grp:
                    copy(p, f"{OUT}/{split}/{c}", "sethy_")
                    report[("sethy", split, c)] += 1
        report[("sethy-unique-photos", "all", c)] = n

    # 3. Outside test: one photo per near-duplicate group, N_OUTSIDE per class.
    pool = defaultdict(list)
    for folder, c in OUTSIDE_MAP:
        paths = [f"{folder}/{f}" for f in images(folder)]
        pool[c] += [(folder, p) for p in pick_distinct(paths, rng)]
    for c in CLASSES:
        rng.shuffle(pool[c])
        for folder, p in pool[c][:N_OUTSIDE]:
            tag = "bd5_" if folder.startswith(BD5) else "rlbd_"
            copy(p, f"{OUTSIDE}/{c}", tag)
            report[("outside", tag.strip("_"), c)] += 1

    # 4. Leaf & Crop: raw single-leaf photos (adds close-up healthy leaves and plain backgrounds).
    #    Own random generator, so adding it does not change the Sethy split or the outside test.
    lc_rng = random.Random(SEED + 1)
    for folder, c in LEAFCROP_MAP:
        groups = group_by_time([f"{folder}/{f}" for f in images(folder)])
        for split, gs in split_groups(groups, lc_rng).items():
            for grp in gs:
                for p in grp:
                    copy(p, f"{OUT}/{split}/{c}", "leafcrop_")
                    report[("leafcrop", split, c)] += 1
        report[("leafcrop-photo-groups", "all", c)] = len(groups)

    lines = [f"{src:22s} {split:6s} {c:22s} {n}" for (src, split, c), n in sorted(report.items())]
    text = "\n".join(lines)
    print(text)
    with open(f"{ROOT}/dataset/prepare_report.txt", "w") as fh:
        fh.write(text + "\n")


if __name__ == "__main__":
    main()
