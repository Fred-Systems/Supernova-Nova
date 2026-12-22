package com.supernova.launcher.ui

// The steps a widget's resize frame counts in per cell: quarters,
// always — the frame snaps to a quarter cell either way, so widgets can
// be sized exactly (halfway and quarter-way alike), and the stored
// position keeps the finest scale its edges need (WorkspaceGeometry).
object WidgetResizeUnits {
    fun of(subgrid: Boolean, onHalfCells: Boolean): Int = 4
}
