package com.supernova.launcher.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetResizeUnitsTest {

    // Quarter steps always: a resize can land exactly on a half or a
    // quarter of a cell, whatever Subgrid positioning says.
    @Test
    fun quarterCellsWithSubgridOff() {
        assertEquals(4, WidgetResizeUnits.of(subgrid = false, onHalfCells = false))
    }

    @Test
    fun quarterCellsWithSubgridOn() {
        assertEquals(4, WidgetResizeUnits.of(subgrid = true, onHalfCells = false))
    }

    @Test
    fun aWidgetOnHalfCellsIsResizedInQuarters() {
        assertEquals(4, WidgetResizeUnits.of(subgrid = false, onHalfCells = true))
    }
}
