#!/usr/bin/env python3
"""Значок приложения «Поворот»: линия поездки между двумя станциями на фоне двух городов.

Рисунок описан здесь один раз, из него получаются векторные слои значка Android,
значок уведомления и картинки для старых версий Android и для iOS. После правки рисунка:

    uv run --with pillow scripts/make_icons.py

Запускать из корня репозитория.
"""

import math
from pathlib import Path

from PIL import Image, ImageDraw

# Цвета линий — из темы приложения (LineColors в ui/kit/RouteTheme.kt).
RED = "#CF2E1F"
PURPLE = "#6A3FB5"
WHITE = "#FFFFFF"

# Холст адаптивного значка Android — 108 единиц; гарантированно видна середина
# диаметром 66. Рисунок целиком лежит в ней.
CANVAS = 108.0

# Линия идёт тремя горизонталями: вправо, назад и снова вправо, между ними — полукруги.
START = (37.0, 36.0)
END = (71.0, 72.0)
TURN_RIGHT = 64.0  # где кончаются верхняя и средняя горизонтали и начинается правый поворот
TURN_LEFT = 44.0
TURN_RADIUS = 9.0
MIDDLE = CANVAS / 2  # средняя горизонталь; здесь же граница двух цветов фона
LINE_WIDTH = 7.5
STATION_RADIUS = 8.0

# Значок уведомления — тот же рисунок на холсте 24 единицы, увеличенный почти до его краёв.
NOTIFICATION_CANVAS = 24.0
NOTIFICATION_SCALE = 0.4222


def line_outline() -> list[tuple[float, float]]:
    """Контур линии: точки её левого края от начала к концу и правого — обратно.
    Концы не скруглены: их закрывают станции."""
    half = LINE_WIDTH / 2
    outer, inner = TURN_RADIUS + half, TURN_RADIUS - half

    def turn(cx: float, cy: float, r: float, side: int) -> list[tuple[float, float]]:
        """Полукруг сверху вниз: side = 1 — выгнут вправо, -1 — влево."""
        angles = [math.pi * i / 180 for i in range(181)]
        return [(cx + side * r * math.sin(a), cy - r * math.cos(a)) for a in angles]

    upper = (TURN_RIGHT, MIDDLE - TURN_RADIUS)
    lower = (TURN_LEFT, MIDDLE + TURN_RADIUS)
    left_edge = turn(*upper, outer, 1) + turn(*lower, inner, -1)
    right_edge = turn(*upper, inner, 1) + turn(*lower, outer, -1)
    return [
        (START[0], START[1] - half),
        *left_edge,
        (END[0], END[1] - half),
        (END[0], END[1] + half),
        *reversed(right_edge),
        (START[0], START[1] + half),
    ]


# --- Векторные слои Android ---


def n(value: float) -> str:
    return f"{value:.2f}".rstrip("0").rstrip(".")


def circle_path(center: tuple[float, float], r: float) -> str:
    cx, cy = center
    return f"M{n(cx - r)},{n(cy)}a{n(r)},{n(r)} 0,1 0,{n(2 * r)} 0a{n(r)},{n(r)} 0,1 0,{n(-2 * r)} 0z"


def line_path() -> str:
    r = n(TURN_RADIUS)
    return (
        f"M{n(START[0])},{n(START[1])}H{n(TURN_RIGHT)}"
        f"A{r},{r} 0,0 1,{n(TURN_RIGHT)} {n(MIDDLE)}H{n(TURN_LEFT)}"
        f"A{r},{r} 0,0 0,{n(TURN_LEFT)} {n(END[1])}H{n(END[0])}"
    )


def vector(comment: str, paths: list[str], canvas: float = CANVAS) -> str:
    body = "\n".join(paths)
    return f"""<?xml version="1.0" encoding="utf-8"?>
<!-- {comment} Файл создан scripts/make_icons.py — правится там. -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="{n(canvas)}dp"
    android:height="{n(canvas)}dp"
    android:viewportWidth="{n(canvas)}"
    android:viewportHeight="{n(canvas)}">
{body}
</vector>
"""


def path(data: str, color: str) -> str:
    return f'    <path\n        android:fillColor="{color}"\n        android:pathData="{data}" />'


def sign_paths() -> list[str]:
    """Рисунок белым: линия и две станции."""
    line = (
        f'    <path\n        android:strokeColor="{WHITE}"\n        android:strokeWidth="{n(LINE_WIDTH)}"'
        f'\n        android:pathData="{line_path()}" />'
    )
    return [line, path(circle_path(START, STATION_RADIUS) + circle_path(END, STATION_RADIUS), WHITE)]


def foreground_xml() -> str:
    return vector("Передний слой значка приложения: линия поездки и две станции.", sign_paths())


def monochrome_xml() -> str:
    """Одноцветный слой для тематических значков: система красит его сама."""
    return vector("Одноцветный слой значка приложения.", sign_paths())


def background_xml() -> str:
    # Фиолетовый лежит поверх сплошного красного, а не встык: на стыке не бывает просвета.
    return vector(
        "Фон значка приложения.",
        [
            path("M0,0h108v108h-108z", RED),
            path(f"M0,{n(MIDDLE)}h108v{n(CANVAS - MIDDLE)}h-108z", PURPLE),
        ],
    )


def notification_xml() -> str:
    shift = n(NOTIFICATION_CANVAS / 2 - MIDDLE * NOTIFICATION_SCALE)
    group = (
        f'    <group\n        android:scaleX="{NOTIFICATION_SCALE}"\n        android:scaleY="{NOTIFICATION_SCALE}"'
        f'\n        android:translateX="{shift}"\n        android:translateY="{shift}">'
    )
    paths = [p.replace("\n", "\n    ").replace("    <path", "        <path", 1) for p in sign_paths()]
    return vector(
        "Значок уведомления. Система рисует его одним цветом, поэтому важен только контур.",
        [group, *paths, "    </group>"],
        NOTIFICATION_CANVAS,
    )


ADAPTIVE_XML = """<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_launcher_background" />
    <foreground android:drawable="@drawable/ic_launcher_foreground" />
    <monochrome android:drawable="@drawable/ic_launcher_monochrome" />
</adaptive-icon>
"""

# --- Картинки ---

SUPERSAMPLE = 4


def render(size: int) -> Image.Image:
    """Значок без маски: видимая середина холста."""
    side = size * SUPERSAMPLE
    scale = side / VISIBLE
    offset = (CANVAS - VISIBLE) / 2

    def p(point: tuple[float, float]) -> tuple[float, float]:
        return ((point[0] - offset) * scale, (point[1] - offset) * scale)

    image = Image.new("RGB", (side, side), RED)
    draw = ImageDraw.Draw(image)
    draw.rectangle((0, p((0, MIDDLE))[1], side, side), fill=PURPLE)
    draw.polygon([p(point) for point in line_outline()], fill=WHITE)
    for center in (START, END):
        x, y = p(center)
        r = STATION_RADIUS * scale
        draw.ellipse((x - r, y - r, x + r, y + r), fill=WHITE)
    # Простое усреднение: LANCZOS даёт каймы вдоль границы красного и фиолетового.
    return image.resize((size, size), Image.BOX)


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
VISIBLE = 72.0


def main() -> None:
    res = Path("androidApp/src/main/res")
    (res / "drawable/ic_launcher_background.xml").write_text(background_xml())
    (res / "drawable/ic_launcher_foreground.xml").write_text(foreground_xml())
    (res / "drawable/ic_launcher_monochrome.xml").write_text(monochrome_xml())
    (res / "drawable/ic_notification.xml").write_text(notification_xml())
    for name in ("ic_launcher", "ic_launcher_round"):
        (res / f"mipmap-anydpi-v26/{name}.xml").write_text(ADAPTIVE_XML)
    # Картинки — для Android 7, где адаптивных значков ещё нет.
    for density, size in DENSITIES.items():
        image = render(size)
        masked(image, 0.22).save(res / f"mipmap-{density}/ic_launcher.png")
        masked(image, 0.5).save(res / f"mipmap-{density}/ic_launcher_round.png")
    # iOS требует значок без прозрачности.
    render(1024).save("iosApp/iosApp/Assets.xcassets/AppIcon.appiconset/app-icon-1024.png")


if __name__ == "__main__":
    main()
