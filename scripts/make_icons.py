#!/usr/bin/env python3
"""Значок приложения: метка на карте и пунктир маршрута к ней.

Рисунок описан здесь один раз, из него получаются векторные слои значка Android
и картинки для старых версий Android и для iOS. После правки рисунка:

    uv run --with pillow scripts/make_icons.py

Запускать из корня репозитория.
"""

import math
from pathlib import Path

from PIL import Image, ImageDraw

# Цвета — из темы приложения (ui/App.kt): основной, его светлый оттенок и цвет маршрута.
GREEN = "#0B7A5C"
MINT = "#D5F2E7"
WHITE = "#FFFFFF"
ORANGE = "#D9622B"

# Холст адаптивного значка Android — 108 единиц; гарантированно видна середина
# диаметром 66. Рисунок целиком лежит в ней.
CANVAS = 108.0

PIN_CENTER = (61.0, 43.0)
PIN_RADIUS = 13.0
PIN_TIP = (61.0, 73.0)
PIN_HOLE = 5.2

ROUTE = ((34.0, 61.0), (32.0, 80.0), (51.0, 87.0), PIN_TIP)  # кривая Безье: начало, две опоры, конец
ROUTE_START = 4.2
ROUTE_DOT = 1.9
ROUTE_STEP = 6.4


def bezier(t: float) -> tuple[float, float]:
    (x0, y0), (x1, y1), (x2, y2), (x3, y3) = ROUTE
    u = 1 - t
    return (
        u**3 * x0 + 3 * u * u * t * x1 + 3 * u * t * t * x2 + t**3 * x3,
        u**3 * y0 + 3 * u * u * t * y1 + 3 * u * t * t * y2 + t**3 * y3,
    )


def route_dots() -> list[tuple[float, float]]:
    """Точки пунктира через равные расстояния вдоль кривой, без крайних: там стоят
    начало маршрута и остриё метки."""
    samples = [bezier(i / 2000) for i in range(2001)]
    dots, travelled, next_at = [], 0.0, ROUTE_START + ROUTE_STEP * 0.75
    for a, b in zip(samples, samples[1:]):
        travelled += math.dist(a, b)
        if travelled >= next_at:
            dots.append(b)
            next_at += ROUTE_STEP
    return [d for d in dots if math.dist(d, PIN_TIP) > ROUTE_STEP * 0.7]


def pin_tangents() -> tuple[tuple[float, float], tuple[float, float]]:
    """Где прямые от острия касаются круга метки: правая и левая точки."""
    (cx, cy), r = PIN_CENTER, PIN_RADIUS
    theta = math.acos(r / math.dist(PIN_CENTER, PIN_TIP))
    dx, dy = r * math.sin(theta), r * math.cos(theta)
    return (cx + dx, cy + dy), (cx - dx, cy + dy)


# --- Векторные слои Android ---


def n(value: float) -> str:
    return f"{value:.2f}".rstrip("0").rstrip(".")


def circle_path(center: tuple[float, float], r: float) -> str:
    cx, cy = center
    return f"M{n(cx - r)},{n(cy)}a{n(r)},{n(r)} 0,1 0,{n(2 * r)} 0a{n(r)},{n(r)} 0,1 0,{n(-2 * r)} 0z"


def pin_path() -> str:
    right, left = pin_tangents()
    r = n(PIN_RADIUS)
    return (
        f"M{n(PIN_TIP[0])},{n(PIN_TIP[1])}L{n(right[0])},{n(right[1])}"
        f"A{r},{r} 0,1 0,{n(left[0])},{n(left[1])}z"
    )


def vector(comment: str, paths: list[str]) -> str:
    body = "\n".join(paths)
    return f"""<?xml version="1.0" encoding="utf-8"?>
<!-- {comment} Файл создан scripts/make_icons.py — правится там. -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
{body}
</vector>
"""


def path(data: str, color: str, extra: str = "") -> str:
    return f'    <path\n        android:fillColor="{color}"{extra}\n        android:pathData="{data}" />'


# Обводка тем же цветом со скруглёнными стыками смягчает остриё метки.
ROUNDED = '\n        android:strokeColor="{0}"\n        android:strokeWidth="2"\n        android:strokeLineJoin="round"'


def foreground_xml() -> str:
    route = "".join(circle_path(dot, ROUTE_DOT) for dot in route_dots())
    return vector(
        "Передний слой значка приложения: метка и пунктир маршрута.",
        [
            path(route + circle_path(ROUTE[0], ROUTE_START), MINT),
            path(pin_path(), WHITE, ROUNDED.format(WHITE)),
            path(circle_path(PIN_CENTER, PIN_HOLE), ORANGE),
        ],
    )


def monochrome_xml() -> str:
    """Одноцветный слой для тематических значков: система красит его сама, поэтому
    середина метки — отверстие, а не цветной круг."""
    route = "".join(circle_path(dot, ROUTE_DOT) for dot in route_dots())
    pin = pin_path() + circle_path(PIN_CENTER, PIN_HOLE)
    return vector(
        "Одноцветный слой значка приложения.",
        [
            path(route + circle_path(ROUTE[0], ROUTE_START), WHITE),
            path(pin, WHITE, '\n        android:fillType="evenOdd"'),
        ],
    )


def background_xml() -> str:
    return vector("Фон значка приложения.", [path("M0,0h108v108h-108z", GREEN)])


ADAPTIVE_XML = """<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_launcher_background" />
    <foreground android:drawable="@drawable/ic_launcher_foreground" />
    <monochrome android:drawable="@drawable/ic_launcher_monochrome" />
</adaptive-icon>
"""

# --- Картинки ---

SUPERSAMPLE = 4


def render(size: int, visible: float) -> Image.Image:
    """Рисунок на зелёном фоне. [visible] — сторона видимой середины холста в его единицах:
    чем меньше, тем крупнее рисунок."""
    side = size * SUPERSAMPLE
    scale = side / visible
    offset = (CANVAS - visible) / 2

    def p(point: tuple[float, float]) -> tuple[float, float]:
        return ((point[0] - offset) * scale, (point[1] - offset) * scale)

    def disc(center: tuple[float, float], r: float, color: str) -> None:
        x, y = p(center)
        draw.ellipse((x - r * scale, y - r * scale, x + r * scale, y + r * scale), fill=color)

    image = Image.new("RGB", (side, side), GREEN)
    draw = ImageDraw.Draw(image)
    for dot in route_dots():
        disc(dot, ROUTE_DOT, MINT)
    disc(ROUTE[0], ROUTE_START, MINT)
    right, left = pin_tangents()
    disc(PIN_CENTER, PIN_RADIUS + 1, WHITE)
    draw.polygon([p(PIN_TIP), p(right), p(left)], fill=WHITE)
    # То же смягчение острия, что обводка в векторном слое.
    draw.line([p(right), p(PIN_TIP), p(left)], fill=WHITE, width=round(2 * scale), joint="curve")
    disc(PIN_TIP, 1, WHITE)
    disc(PIN_CENTER, PIN_HOLE, ORANGE)
    return image.resize((size, size), Image.LANCZOS)


def masked(image: Image.Image, radius_share: float) -> Image.Image:
    """Обрезает картинку по скруглённому квадрату; доля 0.5 даёт круг."""
    size = image.width * SUPERSAMPLE
    mask = Image.new("L", (size, size), 0)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, size - 1, size - 1), radius=size * radius_share, fill=255)
    result = image.convert("RGBA")
    result.putalpha(mask.resize(image.size, Image.LANCZOS))
    return result


# Плотности экрана Android и сторона значка в пикселях.
DENSITIES = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
# Видимая середина холста: адаптивный значок показывает 72 единицы из 108.
LEGACY_VISIBLE = 72.0
# На iOS значок квадратный и без маски, рисунку оставлено чуть больше воздуха.
IOS_VISIBLE = 80.0


def main() -> None:
    res = Path("androidApp/src/main/res")
    (res / "drawable/ic_launcher_background.xml").write_text(background_xml())
    (res / "drawable/ic_launcher_foreground.xml").write_text(foreground_xml())
    (res / "drawable/ic_launcher_monochrome.xml").write_text(monochrome_xml())
    for name in ("ic_launcher", "ic_launcher_round"):
        (res / f"mipmap-anydpi-v26/{name}.xml").write_text(ADAPTIVE_XML)
    # Картинки — для Android 7, где адаптивных значков ещё нет.
    for density, size in DENSITIES.items():
        image = render(size, LEGACY_VISIBLE)
        masked(image, 0.22).save(res / f"mipmap-{density}/ic_launcher.png")
        masked(image, 0.5).save(res / f"mipmap-{density}/ic_launcher_round.png")
    # iOS требует значок без прозрачности.
    render(1024, IOS_VISIBLE).save("iosApp/iosApp/Assets.xcassets/AppIcon.appiconset/app-icon-1024.png")


if __name__ == "__main__":
    main()
