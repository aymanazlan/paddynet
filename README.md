# PaddyNet

**Real-time mobile application for rice leaf disease detection.**
Final Year Project, Bachelor of Information Systems (Hons.) Intelligent Systems Engineering, UiTM.

PaddyNet is an offline-first Android app. A farmer points the camera at a rice leaf (or picks a photo from the gallery), and an on-device MobileNetV4 model tells them whether the leaf shows **Bacterial Leaf Blight, Blast, Brown Spot** or is **healthy**, with a confidence score and treatment steps.

## Features

- Camera capture, live scan mode and gallery picker (CameraX)
- On-device inference with TensorFlow Lite (LiteRT), no internet needed
- Test-time augmentation (original, horizontal flip, brightness) for steadier predictions
- "Not sure, retake" warning when confidence is below 70%, plus a leaf-colour check that rejects non-leaf photos
- Scan history with Room database, CSV export, and a "was this right?" feedback card
- Treatment checklist per disease and a 7-day re-check reminder (WorkManager)
- Map of your own geotagged scans with a simple outbreak warning (3+ same-disease scans within 1 km in 14 days)
- English and Bahasa Melayu, light and dark theme
- Optional, consent-based online sync to a web admin dashboard (results only, never photos)

## Model

| | |
|---|---|
| Architecture | MobileNetV4 Conv Small (PyTorch `timm`), fine-tuned |
| Input | 224 x 224 RGB, ImageNet normalisation |
| Classes | Bacterial Leaf Blight, Blast, Brown Spot, Normal |
| Export | TFLite via LiteRT Torch, outputs logits (softmax applied in the app) |
| Dataset | 12,910 images from PaddyDoctor, Sethy et al. and Mendeley Leaf & Crop, split 70/15/15 (9,024 / 1,920 / 1,966) |
| Test accuracy | **95.82%** on the PaddyDoctor test set (macro F1 0.949), 96.08% on the full combined test set |

The split groups augmented copies and burst shots of the same leaf together, so near-duplicate images never appear in both training and test. See [`training/`](training/).

## Repository layout

```
android-app/   Kotlin Android app (Android Studio, Views/XML)
training/      Data preparation, training notebook (Google Colab) and TFLite evaluation script
```

The admin dashboard lives in a separate repo: [aymanazlan/paddynet-admin](https://github.com/aymanazlan/paddynet-admin) (live at https://paddynet-admin.pages.dev).

## Tech stack

Kotlin, Android Studio, CameraX, TensorFlow Lite (LiteRT), Room, WorkManager, osmdroid, Python, PyTorch, timm, Google Colab, Supabase.

## Build

1. Open `android-app/` in Android Studio (JDK 17).
2. Make sure `app/src/main/assets/paddynet_v2_small.tflite` is present.
3. Run on a device with Android 7.0 (API 24) or newer.

Tested on a Xiaomi 14T.

## Limitations

The training images come mostly from public datasets (India and Bangladesh). Accuracy on photos taken in very different conditions is lower, which is why the app warns the user when it is not confident. Adding photos of Malaysian rice varieties (such as MR219) is planned future work.

## Author

Muhammad Aiman Bin Azlan, UiTM
