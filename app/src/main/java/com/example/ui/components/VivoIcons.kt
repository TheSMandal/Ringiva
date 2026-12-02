package com.example.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/**
 * Vivo stock icons, traced from the user's own Vivo screenshots
 * (1000202988 dark dialler, 1000202990 light dialler, 924x2048).
 * The v15 gen-v15.py IC paths were proven wrong by the user and are NOT
 * used here. Each silhouette was traced from the screenshot mask and
 * overlay-compared with cairosvg renders:
 *   Dial handset  IoU 0.957 (dark) / 0.905 (light)
 *   Contacts      IoU 0.945 (dark) / 0.935 (light)
 *   Favourites    IoU 0.960 (dark) / 0.955 (light)
 * Fill is black; callers tint via Icon(tint = ...).
 */

private fun tracedIcon(
    name: String,
    pathData: String,
    viewportWidth: Float,
    viewportHeight: Float
): ImageVector {
    return ImageVector.Builder(
        name = name,
        defaultWidth = viewportWidth.dp,
        defaultHeight = viewportHeight.dp,
        viewportWidth = viewportWidth,
        viewportHeight = viewportHeight
    ).addPath(
        pathData = PathParser().parsePathString(pathData).toPathNodes(),
        fill = SolidColor(Color.Black)
    ).build()
}

// Chunky tilted receiver, bbox 46x46px in the Vivo screenshot
// (x131-176, y1888-1933): bulbous earpiece top-left, bulbous mouthpiece
// bottom-right, thick curved band, smooth concave inner curve.
val VivoDialIcon: ImageVector = tracedIcon(
    name = "vivo_dial",
    pathData = "M4.0 0.5 L11.0 0.5 L11.5 1.0 L11.5 2.0 L13.5 4.0 L13.5 5.0 L15.5 7.0 L15.5 8.0 L16.5 9.0 L16.5 11.0 L15.5 12.0 L15.5 14.0 L14.5 15.0 L14.5 16.0 L13.5 17.0 L13.5 24.0 L15.5 26.0 L15.5 27.0 L18.0 29.5 L19.0 29.5 L21.0 31.5 L29.0 31.5 L30.0 30.5 L31.0 30.5 L32.0 29.5 L33.0 29.5 L34.0 28.5 L36.0 28.5 L37.0 29.5 L38.0 29.5 L40.0 31.5 L41.0 31.5 L44.5 35.0 L44.5 41.0 L44.0 41.5 L43.0 41.5 L42.0 42.5 L41.0 42.5 L40.0 43.5 L38.0 43.5 L37.0 44.5 L21.0 44.5 L20.0 43.5 L19.0 43.5 L18.0 42.5 L16.0 42.5 L14.0 40.5 L13.0 40.5 L11.0 38.5 L10.0 38.5 L8.5 37.0 L8.5 36.0 L3.5 31.0 L3.5 30.0 L2.5 29.0 L2.5 27.0 L1.5 26.0 L1.5 25.0 L0.5 24.0 L0.5 8.0 L1.5 7.0 L1.5 5.0 L2.5 4.0 L2.5 2.0 L4.0 0.5 Z",
    viewportWidth = 46f,
    viewportHeight = 46f
)

// Two overlapping persons, bbox 58x48px (x433-490, y1887-1934):
// front head a full circle, back head only its right crescent, front
// shoulders a wide dome, back shoulder a thin right sliver. Four
// subpaths (the shapes touch only at corners in the screenshot).
val VivoContactsIcon: ImageVector = tracedIcon(
    name = "vivo_contacts",
    pathData = "M16.0 26.5 L27.0 26.5 L28.0 27.5 L30.0 27.5 L31.0 28.5 L32.0 28.5 L33.0 29.5 L34.0 29.5 L35.0 30.5 L36.0 30.5 L40.5 35.0 L40.5 36.0 L41.5 37.0 L41.5 38.0 L42.5 39.0 L42.5 40.0 L43.5 41.0 L43.5 44.0 L42.0 45.5 L41.0 45.5 L40.0 46.5 L3.0 46.5 L2.0 45.5 L1.0 45.5 L0.5 45.0 L0.5 38.0 L1.5 37.0 L1.5 36.0 L7.0 30.5 L8.0 30.5 L10.0 28.5 L11.0 28.5 L12.0 27.5 L15.0 27.5 L16.0 26.5 Z M17.0 0.5 L26.0 0.5 L27.0 1.5 L28.0 1.5 L30.5 4.0 L30.5 5.0 L31.5 6.0 L31.5 7.0 L32.5 8.0 L32.5 14.0 L31.5 15.0 L31.5 17.0 L30.5 18.0 L30.5 19.0 L29.0 20.5 L28.0 20.5 L26.0 22.5 L24.0 22.5 L23.0 23.5 L20.0 23.5 L19.0 22.5 L17.0 22.5 L15.0 20.5 L14.0 20.5 L12.5 19.0 L12.5 18.0 L10.5 16.0 L10.5 7.0 L12.5 5.0 L12.5 4.0 L15.0 1.5 L16.0 1.5 L17.0 0.5 Z M34.0 0.5 L39.0 0.5 L40.0 1.5 L41.0 1.5 L43.5 4.0 L43.5 5.0 L44.5 6.0 L44.5 7.0 L45.5 8.0 L45.5 14.0 L44.5 15.0 L44.5 17.0 L40.0 21.5 L39.0 21.5 L38.0 22.5 L37.0 22.5 L36.0 23.5 L33.0 23.5 L32.5 23.0 L33.5 22.0 L33.5 21.0 L35.5 19.0 L35.5 17.0 L36.5 16.0 L36.5 14.0 L37.5 13.0 L37.5 10.0 L36.5 9.0 L36.5 6.0 L35.5 5.0 L35.5 3.0 L33.5 1.0 L34.0 0.5 Z M38.0 26.5 L40.0 26.5 L41.0 27.5 L43.0 27.5 L44.0 28.5 L45.0 28.5 L46.0 29.5 L47.0 29.5 L49.0 31.5 L50.0 31.5 L53.5 35.0 L53.5 36.0 L54.5 37.0 L54.5 38.0 L55.5 39.0 L55.5 40.0 L56.5 41.0 L56.5 44.0 L55.0 45.5 L54.0 45.5 L53.0 46.5 L50.0 46.5 L49.5 46.0 L49.5 43.0 L48.5 42.0 L48.5 41.0 L47.5 40.0 L47.5 39.0 L46.5 38.0 L46.5 37.0 L45.5 36.0 L45.5 35.0 L44.5 34.0 L44.5 33.0 L40.0 28.5 L39.0 28.5 L37.5 27.0 L38.0 26.5 Z",
    viewportWidth = 58f,
    viewportHeight = 48f
)

// Plump classic 5-point star, bbox 55x54px (x743-797, y1883-1936),
// slightly rounded points (the trace follows the raster edge).
val VivoFavIcon: ImageVector = tracedIcon(
    name = "vivo_fav",
    pathData = "M25.0 0.5 L29.0 0.5 L29.5 1.0 L29.5 2.0 L30.5 3.0 L30.5 4.0 L31.5 5.0 L31.5 6.0 L32.5 7.0 L32.5 8.0 L33.5 9.0 L33.5 10.0 L34.5 11.0 L34.5 12.0 L35.5 13.0 L35.5 14.0 L37.0 15.5 L42.0 15.5 L43.0 16.5 L48.0 16.5 L49.0 17.5 L53.0 17.5 L53.5 18.0 L53.5 22.0 L44.0 31.5 L43.0 31.5 L42.5 32.0 L42.5 38.0 L43.5 39.0 L43.5 45.0 L44.5 46.0 L44.5 51.0 L43.0 52.5 L42.0 52.5 L41.0 51.5 L40.0 51.5 L39.0 50.5 L38.0 50.5 L37.0 49.5 L36.0 49.5 L35.0 48.5 L34.0 48.5 L33.0 47.5 L32.0 47.5 L30.0 45.5 L29.0 45.5 L28.0 44.5 L26.0 44.5 L25.0 45.5 L24.0 45.5 L23.0 46.5 L22.0 46.5 L21.0 47.5 L20.0 47.5 L19.0 48.5 L18.0 48.5 L16.0 50.5 L15.0 50.5 L14.0 51.5 L12.0 51.5 L11.0 52.5 L8.5 50.0 L8.5 47.0 L9.5 46.0 L9.5 42.0 L10.5 41.0 L10.5 37.0 L11.5 36.0 L11.5 34.0 L10.5 33.0 L10.5 32.0 L10.0 31.5 L9.0 31.5 L8.5 31.0 L8.5 30.0 L7.0 28.5 L6.0 28.5 L4.5 27.0 L4.5 26.0 L3.0 24.5 L2.0 24.5 L0.5 23.0 L0.5 18.0 L1.0 17.5 L4.0 17.5 L5.0 16.5 L10.0 16.5 L11.0 15.5 L16.0 15.5 L17.0 14.5 L18.0 14.5 L18.5 14.0 L18.5 12.0 L19.5 11.0 L19.5 10.0 L20.5 9.0 L20.5 8.0 L21.5 7.0 L21.5 6.0 L23.5 4.0 L23.5 2.0 L25.0 0.5 Z",
    viewportWidth = 55f,
    viewportHeight = 54f
)

// ---------------------------------------------------------------------------
// Social brand icons (About screen) — standard brand SVG paths.
// ---------------------------------------------------------------------------

val SocialFacebookIcon: ImageVector = ImageVector.Builder(
    name = "social_facebook",
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f
).addPath(
    pathData = PathParser().parsePathString("M24 12.073c0-6.627-5.373-12-12-12s-12 5.373-12 12c0 5.99 4.388 10.954 10.125 11.854v-8.385H7.078v-3.47h3.047V9.43c0-3.007 1.792-4.669 4.533-4.669 1.312 0 2.686.235 2.686.235v2.953H15.83c-1.491 0-1.956.925-1.956 1.874v2.25h3.328l-.532 3.47h-2.796v8.385C19.612 23.027 24 18.062 24 12.073z").toPathNodes(),
    fill = SolidColor(Color(0xFF1877F2))
).build()

val SocialInstagramIcon: ImageVector = ImageVector.Builder(
    name = "social_instagram",
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f
).addPath(
    pathData = PathParser().parsePathString("M8 2.5h8a5.5 5.5 0 0 1 5.5 5.5v8a5.5 5.5 0 0 1-5.5 5.5H8A5.5 5.5 0 0 1 2.5 16V8A5.5 5.5 0 0 1 8 2.5Z M7.5 12a4.5 4.5 0 1 0 9 0a4.5 4.5 0 1 0 -9 0").toPathNodes(),
    fill = null,
    stroke = SolidColor(Color(0xFFE1306C)),
    strokeLineWidth = 2f,
    strokeLineCap = StrokeCap.Round,
    strokeLineJoin = StrokeJoin.Round
).addPath(
    pathData = PathParser().parsePathString("M15.8 6.6a1.6 1.6 0 1 0 3.2 0a1.6 1.6 0 1 0 -3.2 0").toPathNodes(),
    fill = SolidColor(Color(0xFFE1306C))
).build()

val SocialXIcon: ImageVector = tracedIcon(
    name = "social_x",
    pathData = "M18.901 1.153h3.68l-8.04 9.19L24 22.846h-7.406l-5.8-7.584-6.638 7.584H.474l8.6-9.83L0 1.154h7.594l5.243 6.932ZM17.61 20.644h2.039L6.486 3.24H4.298Z",
    viewportWidth = 24f,
    viewportHeight = 24f
)

val SocialThreadsIcon: ImageVector = ImageVector.Builder(
    name = "social_threads",
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f
).addPath(
    pathData = PathParser().parsePathString("M4.5 11a6.5 6.5 0 1 0 13 0a6.5 6.5 0 1 0 -13 0 M11 7.5a3.5 3.5 0 1 1 0 7 3.5 3.5 0 0 1 0-7 M14.5 11v4.5c0 2.2-1.8 4-4 4").toPathNodes(),
    fill = null,
    stroke = SolidColor(Color.Black),
    strokeLineWidth = 2f,
    strokeLineCap = StrokeCap.Round,
    strokeLineJoin = StrokeJoin.Round
).build()

val SocialGithubIcon: ImageVector = tracedIcon(
    name = "social_github",
    pathData = "M12 .297c-6.63 0-12 5.373-12 12 0 5.303 3.438 9.8 8.205 11.385.6.113.82-.258.82-.577 0-.285-.01-1.04-.015-2.04-3.338.724-4.042-1.61-4.042-1.61C4.422 18.07 3.633 17.7 3.633 17.7c-1.087-.744.084-.729.084-.729 1.205.084 1.838 1.236 1.838 1.236 1.07 1.835 2.809 1.305 3.495.998.108-.776.417-1.305.76-1.605-2.665-.3-5.466-1.332-5.466-5.93 0-1.31.465-2.38 1.235-3.22-.135-.303-.54-1.523.105-3.176 0 0 1.005-.322 3.3 1.23.96-.267 1.98-.399 3-.405 1.02.006 2.04.138 3 .405 2.28-1.552 3.285-1.23 3.285-1.23.645 1.653.24 2.873.12 3.176.765.84 1.23 1.91 1.23 3.22 0 4.61-2.805 5.625-5.475 5.92.42.36.81 1.096.81 2.22 0 1.606-.015 2.896-.015 3.286 0 .315.21.69.825.57C20.565 22.092 24 17.592 24 12.297c0-6.627-5.373-12-12-12",
    viewportWidth = 24f,
    viewportHeight = 24f
)

// ---------------------------------------------------------------------------
// Dot glyphs, measured from the Vivo screenshots (924x2048) and scaled to dp.
// ---------------------------------------------------------------------------

// Floating restore tile glyph (85x93dp tile): 2 rows of 3 dots + 1 dot
// below, ALL dots 20px in the 201x238px Vivo tile (pitch 31px horizontal /
// 30px vertical; centres rows y1607/1637, single y1668; cols x134/165/196).
// Scaled x0.423 to the 85dp tile. Dot radius 4.2dp.
val VivoTileDotRadiusDp = 4.2f
val VivoTileDotCentersDp: List<Pair<Float, Float>> = listOf(
    29.2f to 40.6f, 42.3f to 40.6f, 55.4f to 40.6f,
    29.2f to 53.3f, 42.3f to 53.3f, 55.4f to 53.3f,
    42.3f to 66.4f
)

// Small dot-grid (keypad bottom row, 21x21dp glyph): 7 dots, ALL 12px in
// the 55x55px Vivo glyph (pitch 22px; centres x89/111/132,
// y1704/1726/1747). Scaled x0.382. Dot radius 2.3dp.
val VivoGridDotRadiusDp = 2.3f
val VivoGridDotCentersDp: List<Pair<Float, Float>> = listOf(
    2.3f to 2.3f, 10.7f to 2.3f, 18.7f to 2.3f,
    2.3f to 10.7f, 10.7f to 10.7f, 18.7f to 10.7f,
    10.7f to 18.7f
)
