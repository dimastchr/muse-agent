#!/usr/bin/env python3
"""Buat ikon Muse Agent dari logo maskot biru 3D pilihan pengguna.

Sumber: berkas logo sumber yang ditunjuk LOGO_SRC
(maskot biru 3D, wajah krem, pipi pink, latar biru sangat muda).

Latar putih krem dibersihkan menjadi transparan dengan flood-fill
dari tepi gambar. Maskot dan gelembung chat adalah dua komponen
terbesar; bayangan lantai dan sisa gumpalan dibuang. Wajah putih
krem tidak ikut hilang karena tertutup badan maskot dan tidak
terhubung ke tepi gambar.

Hasil:
- drawable-nodpi/ic_launcher_foreground.png: foreground adaptif
  432x432 di atas latar putih krem ic_launcher_background.xml
  (#FFF4EF). Skala dan posisi dihitung dari piksel terluar maskot
  + gelembung supaya keduanya sebesar mungkin tetapi tetap utuh
  di dalam masker lingkaran launcher (jari-jari aman 140 px dari
  tengah kanvas 432, di dalam lingkaran tampil berjari-jari 144).
- drawable-nodpi/ic_app_logo.png: logo besar untuk kepala daftar
  akun dan layar terkunci di dalam aplikasi (tanpa masker
  launcher, jadi maskot memenuhi bidangnya).
- mipmap-*/ic_launcher.png: ikon legacy semua densitas berlatar
  putih krem, maskot besar memenuhi ikon.
"""
from PIL import Image, ImageFilter
import numpy as np
import os
from scipy import ndimage

SRC = os.environ.get("LOGO_SRC", "logo-source.webp")
APP = os.path.dirname(os.path.abspath(__file__))
BG = (234, 243, 255)  # biru sangat muda, sama dengan ic_launcher_background.xml

im = Image.open(SRC).convert("RGB")
arr = np.asarray(im).astype(np.int16)
mx = arr.max(axis=2)
sat = mx - arr.min(axis=2)

# Kandidat latar: sangat terang dan hampir tak berwarna (putih krem
# latar). Badan maskot lebih jenuh warnanya, jadi tidak ikut.
# Hanya kandidat yang terhubung ke tepi gambar yang dibuang, jadi
# wajah putih krem di tengah maskot tetap utuh.
candidate = (mx > 230) & (sat < 35)
labels, _ = ndimage.label(candidate)
edge_labels = set(np.unique(np.concatenate(
    [labels[0, :], labels[-1, :], labels[:, 0], labels[:, -1]])))
edge_labels.discard(0)
background = np.isin(labels, list(edge_labels))

# Pertahankan dua komponen terbesar saja: maskot dan gelembung
# chat. Bayangan lantai dan gumpalan kecil lain dibuang.
fg_labels, count = ndimage.label(~background)
sizes = ndimage.sum(~background, fg_labels, range(1, count + 1))
order = np.argsort(sizes)[::-1]
keep_labels = [int(order[0] + 1)]
if len(order) > 1 and sizes[order[1]] > sizes[order[0]] * 0.01:
    keep_labels.append(int(order[1] + 1))
keep = np.isin(fg_labels, keep_labels)

alpha = np.where(keep, 255, 0).astype(np.uint8)
# Kecilkan tepi sedikit untuk membuang halo krem, lalu haluskan.
alpha_img = Image.fromarray(alpha, "L").filter(ImageFilter.MinFilter(5))
alpha_img = alpha_img.filter(ImageFilter.GaussianBlur(1.2))

rgba = np.dstack([np.asarray(im), np.asarray(alpha_img)])
icon = Image.fromarray(rgba, "RGBA")
bbox = icon.getbbox()
icon = icon.crop(bbox)
print(f"maskot terpotong: {icon.width}x{icon.height} px dari bbox {bbox}")



def compose_height(canvas_size: int, height_fraction: float,
                   with_bg: bool) -> Image.Image:
    """Maskot setinggi height_fraction kanvas, di tengah."""
    canvas = Image.new("RGBA", (canvas_size, canvas_size),
                       (*BG, 255) if with_bg else (0, 0, 0, 0))
    target_h = int(canvas_size * height_fraction)
    target_w = max(1, round(icon.width * target_h / icon.height))
    if target_w > canvas_size:
        target_w = canvas_size
        target_h = max(1, round(icon.height * target_w / icon.width))
    scaled = icon.resize((target_w, target_h), Image.LANCZOS)
    canvas.alpha_composite(
        scaled, ((canvas_size - target_w) // 2, (canvas_size - target_h) // 2))
    return canvas


def compose_adaptive(canvas_size: int = 432, safe_radius: float = 140.0) -> Image.Image:
    """Foreground adaptif: maskot + gelembung sebesar mungkin tetapi
    seluruh pikselnya tetap di dalam lingkaran aman masker launcher.

    Pusat putaran dipilih yang meminimalkan jarak piksel terluar
    (gelembung di pojok kanan atas membuat pusat terbaik bergeser
    dari tengah kotak pembatas), lalu skala diatur supaya piksel
    terluar tepat di jari-jari aman.
    """
    alpha_arr = np.asarray(icon)[:, :, 3]
    ys, xs = np.where(alpha_arr > 128)
    pts = np.column_stack([xs, ys])[::10].astype(float)
    best_r, best_c = None, (icon.width / 2, icon.height / 2)
    for cx in range(int(icon.width * 0.35), int(icon.width * 0.65), 8):
        for cy in range(int(icon.height * 0.35), int(icon.height * 0.65), 8):
            r = np.hypot(pts[:, 0] - cx, pts[:, 1] - cy).max()
            if best_r is None or r < best_r:
                best_r, best_c = r, (cx, cy)
    # Haluskan pencarian di sekitar pusat terbaik kasar.
    for cx in range(best_c[0] - 8, best_c[0] + 9, 2):
        for cy in range(best_c[1] - 8, best_c[1] + 9, 2):
            r = np.hypot(pts[:, 0] - cx, pts[:, 1] - cy).max()
            if r < best_r:
                best_r, best_c = r, (cx, cy)
    scale = safe_radius / best_r
    target_w = max(1, round(icon.width * scale))
    target_h = max(1, round(icon.height * scale))
    scaled = icon.resize((target_w, target_h), Image.LANCZOS)
    canvas = Image.new("RGBA", (canvas_size, canvas_size), (0, 0, 0, 0))
    x = round(canvas_size / 2 - best_c[0] * scale)
    y = round(canvas_size / 2 - best_c[1] * scale)
    canvas.alpha_composite(scaled, (x, y))
    print(f"adaptif: maskot {target_w}x{target_h} px di kanvas "
          f"{canvas_size}, pusat {best_c}, jari-jari terluar "
          f"{best_r * scale:.1f} px (aman <= {safe_radius})")
    return canvas


fg_dir = os.path.join(APP, "res", "drawable-nodpi")
os.makedirs(fg_dir, exist_ok=True)
compose_adaptive().save(os.path.join(fg_dir, "ic_launcher_foreground.png"))

# Logo di dalam aplikasi (kepala daftar akun, layar terkunci):
# tanpa masker launcher, maskot dibuat besar memenuhi bidang.
compose_height(512, 0.96, with_bg=False).save(
    os.path.join(fg_dir, "ic_app_logo.png"))

# Ikon legacy untuk Android di bawah 8.0: berlatar putih krem,
# maskot besar karena tidak ada masker adaptif.
for density, size in [("mdpi", 48), ("hdpi", 72), ("xhdpi", 96),
                      ("xxhdpi", 144), ("xxxhdpi", 192)]:
    d = os.path.join(APP, "res", f"mipmap-{density}")
    os.makedirs(d, exist_ok=True)
    compose_height(size, 0.94, with_bg=True).save(
        os.path.join(d, "ic_launcher.png"))

print("ikon selesai: ic_launcher_foreground.png + ic_app_logo.png "
      "+ mipmap-*/ic_launcher.png")
