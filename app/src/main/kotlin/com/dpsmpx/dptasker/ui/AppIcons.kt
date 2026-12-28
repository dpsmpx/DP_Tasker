package com.dpsmpx.dptasker.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

object AppIcons {

    val Play = icon("Play", "M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0 M10 8l6 4-6 4z")
    val Add = icon("Add", "M12 5v14 M5 12h14")
    val Clock = icon("Clock", "M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0 M12 7v5l3.5 2")
    val Close = icon("Close", "M6 6l12 12 M18 6L6 18")
    val Delete = icon("Delete", "M5 7h14 M10 4h4 M7 7l1 13h8l1 -13 M10.5 10.5v6 M13.5 10.5v6")
    val ExpandMore = icon("ExpandMore", "M6 9l6 6l6 -6")
    val ExpandRight = icon("ExpandRight", "M9 6l6 6l-6 6")
    val Keyboard = icon("Keyboard", "M3.5 6.5h17v11h-17z M7 10h1 M11 10h2 M16 10h1 M8 14h8")
    val Remove = icon("Remove", "M5 12h14")
    val Search = icon("Search", "M4 10.5a6.5 6.5 0 1 0 13 0a6.5 6.5 0 1 0 -13 0 M15.5 15.5L20 20")
    val Settings = icon("Settings", "M4 7h4 M12 7h8 M10 5v4 M4 17h10 M18 17h2 M16 15v4")
    val Sort = icon("Sort", "M4 7h16 M4 12h11 M4 17h6")
    val TaskDone = icon("TaskDone", "M4 12a8 8 0 1 0 16 0a8 8 0 1 0 -16 0 M8.5 12.5l2.5 2.5l4.5 -5")
    val TaskOpen = icon("TaskOpen", "M4 12a8 8 0 1 0 16 0a8 8 0 1 0 -16 0")

    private fun icon(name: String, path: String, filled: Boolean = false, width: Float = 2f): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
            .addPath(
                pathData = addPathNodes(path),
                fill = if (filled) SolidColor(Color.Black) else null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = width,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
            .build()
}
