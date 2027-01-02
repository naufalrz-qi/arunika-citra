package id.arunika.citra.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

private fun icon(line: String, fill: String? = null): ImageVector =
    ImageVector.Builder("citra", 24.dp, 24.dp, 24f, 24f).apply {
        if (fill != null) addPath(PathParser().parsePathString(fill).toNodes(), fill = SolidColor(Color.White))
        if (line.isNotEmpty()) addPath(
            PathParser().parsePathString(line).toNodes(), stroke = SolidColor(Color.White),
            strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
        )
    }.build()

object Icons {
    val Back = icon("M15,5 L8,12 L15,19")
    val Close = icon("M6,6 L18,18 M18,6 L6,18")
    val Check = icon("M5,12.5 L10,17.5 L19,7")
    val Plus = icon("M12,5 V19 M5,12 H19")
    val More = icon("", "M12,4.5 a1.7,1.7 0 1,0 0.01,0z M12,10.3 a1.7,1.7 0 1,0 0.01,0z M12,16.1 a1.7,1.7 0 1,0 0.01,0z")
    val Gear = icon("M4,7 H13 M17,7 H20 M4,17 H7 M11,17 H20 M15,5 a2,2 0 1,0 0.01,0z M9,15 a2,2 0 1,0 0.01,0z")
    val Play = icon("", "M8,5 L19,12 L8,19z")
    val Pause = icon("", "M7,5 h3.5 v14 h-3.5z M13.5,5 h3.5 v14 h-3.5z")
    val Undo = icon("M9,6 L5,10 L9,14 M5,10 H14 a5,5 0 0,1 0,10 H11")
    val Redo = icon("M15,6 L19,10 L15,14 M19,10 H10 a5,5 0 0,0 0,10 H13")
    val Split = icon("M12,3 V21 M8,8 H4 V16 H8 M16,8 H20 V16 H16")
    val Trash = icon("M5,7 H19 M9,7 V4 H15 V7 M7,7 L8,20 H16 L17,7")
    val Copy = icon("M9,9 H20 V20 H9z M15,9 V4 H4 V15 H9")
    val Paste = icon("M8,5 H5 V21 H19 V5 H16 M8,3 H16 V7 H8z M9,12 H15 M9,16 H13")
    val Speed = icon("M4,17 a8.5,8.5 0 1,1 16,0 M12,15 L16,9.5")
    val Transition = icon("M4,6 V18 L12,12z M20,6 V18 L12,12z")
    val Volume = icon("M4,10 V14 H8 L13,18 V6 L8,10z M16,9 a4.5,4.5 0 0,1 0,6 M18.5,6.5 a8,8 0 0,1 0,11")
    val Text = icon("M5,7 V5 H19 V7 M12,5 V19 M9,19 H15")
    val Shape = icon("M4,4 H13 V13 H4z M15,10 a5,5 0 1,1 -5,5")
    val Line = icon("M5,19 L19,5")
    val Triangle = icon("M12,5 L20,19 H4z")
    val Ellipse = icon("M12,5 a7,7 0 1,0 0.01,0z")
    val Rect = icon("M4,6 H20 V18 H4z")
    val Size = icon("M4,9 V4 H9 M20,15 V20 H15 M4,4 L10,10 M20,20 L14,14")
    val Keyframe = icon("M12,4 L20,12 L12,20 L4,12z")
    val KeyframeOn = icon("M12,4 L20,12 L12,20 L4,12z", "M12,4 L20,12 L12,20 L4,12z")
    val Color = icon("M12,3 a9,9 0 1,0 0.01,0z", "M12,3 a9,9 0 0,1 0,18z")
    val Beat = icon("M4,10 V14 M8,5 V19 M12,9 V15 M16,5 V19 M20,10 V14")
    val Effects = icon("M11,5 L13,11 L19,13 L13,15 L11,21 L9,15 L3,13 L9,11z M19,3 V7 M17,5 H21")
    val Motion = icon("M12,7 L17,12 L12,17 L7,12z M3,9 V15 M21,9 V15")
    val Tilt = icon("M6,4 L18,8 V16 L6,20z M3,12 H21")
    val Filter = icon("M12,4 a5,5 0 1,0 0.01,0z M8.5,10 a5,5 0 1,0 0.01,0z M15.5,10 a5,5 0 1,0 0.01,0z")
    val Hd = icon("M3,6 H21 V18 H3z M7,9.5 V14.5 M11,9.5 V14.5 M7,12 H11 M14,9.5 V14.5 H15 a2.5,2.5 0 0,0 0,-5z")
    val Mask = icon("M3,5 H21 V19 H3z M12,8 a4,4 0 1,0 0.01,0z")
    val Chroma = icon("M4,20 L13,11 M11,9 L15,13 M12.5,10.5 L16,5 L19,8 L14,12z M17,16 v4 M15,18 h4")
    val Layers = icon("M12,4 L21,9 L12,14 L3,9z M4,13.5 L12,18 L20,13.5")
    val Group = icon("M4,8 V4 H8 M16,4 H20 V8 M20,16 V20 H16 M8,20 H4 V16 M8,8 H16 V16 H8z")
    val Open = icon("M4,7 V19 H20 V9 H12 L10,7z M12,12 V16 M10,14 H14")
    val Lyrics = icon("M3,6 H13 M3,11 H11 M3,16 H9 M16,17 V5 L20,8 M16,17 A2.5,2.5 0 1 1 11,17 A2.5,2.5 0 1 1 16,17z")
    val Scenes = icon("M3,6 H9 V18 H3z M12,3 V21 M15,6 H21 V18 H15z")
    val Track = icon("M12,6.5 a5.5,5.5 0 1,0 0.01,0z M12,3 V6.5 M12,17.5 V21 M3,12 H6.5 M17.5,12 H21", "M12,10.3 a1.7,1.7 0 1,0 0.01,0z")
    val Flag = icon("M6,21 V4 M6,4 H18 L15,8.5 L18,13 H6")
    val Eye = icon("M2.5,12 C6,6 18,6 21.5,12 C18,18 6,18 2.5,12z M12,9.5 a2.5,2.5 0 1,0 0.01,0z")
    val EyeOff = icon("M2.5,12 C6,6 18,6 21.5,12 C18,18 6,18 2.5,12z M5,20 L19,4")
    val Video = icon("M3.5,6.5 H15 V17.5 H3.5z M15,11 L20.5,7.5 V16.5 L15,13")
    val Image = icon("M4,5 H20 V19 H4z M4,16.5 L9,11.5 L13,15.5 L15.5,13 L20,17.5 M15.5,7.8 a1,1 0 1,0 0.01,0z")
    val Lock = icon("M6,11 H18 V20 H6z M8.5,11 V8 a3.5,3.5 0 0,1 7,0 V11")
    val Unlock = icon("M6,11 H18 V20 H6z M8.5,11 V8 a3.5,3.5 0 0,1 6.8,-1.2")
    val Up = icon("M12,19 V5 M6,11 L12,5 L18,11")
    val Down = icon("M12,5 V19 M6,13 L12,19 L18,13")
    val Music = icon("M9,18 V5 L19,3.5 V16 M6.5,15.5 a2.5,2.5 0 1,0 0.01,0z M16.5,13.5 a2.5,2.5 0 1,0 0.01,0z")
    val Relink = icon("M4,12 a8,8 0 0,1 14,-5 M18,3 V7 H14 M20,12 a8,8 0 0,1 -14,5 M6,21 V17 H10")
    val Select = icon("M4,8 L6.5,10.5 L11,5.5 M4,17 L6.5,19.5 L11,14.5 M14,8 H20 M14,17 H20")
    val Prev = icon("M14,6 L8,12 L14,18")
    val Next = icon("M10,6 L16,12 L10,18")
    val AlignLeft = icon("M4,6 H20 M4,12 H13 M4,18 H17")
    val AlignCenter = icon("M4,6 H20 M7.5,12 H16.5 M6,18 H18")
    val AlignRight = icon("M4,6 H20 M11,12 H20 M7,18 H20")
}
