package com.violinassistant.omr.engine

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal object StaffLineDetector {

    data class PageStaffResult(
        val lineThickness: Int,
        val pageStaffSpace: Double,
        val staves: List<TrackedStaffGroup>
    )

    fun detectPageStaves(mask: ByteArray, w: Int, h: Int): PageStaffResult {
        val (lineThick, pageSpace) = estimatePageStaffMetrics(mask, w, h)
        val numStrips = 6
        val marginX = (w * 0.03).roundToInt()
        val usableW = (w - marginX * 2).coerceAtLeast(numStrips * 10)
        val stripW = usableW / numStrips
        val minHorizRun = max(16, (pageSpace * 1.8).roundToInt()).coerceAtMost(stripW / 2)
        val maxVertRun = max(lineThick * 2 + 2, (pageSpace * 0.34).roundToInt()).coerceAtMost(12)

        val stripCenters = DoubleArray(numStrips) { s -> marginX + (s + 0.5) * stripW }
        val stripStaves = Array(numStrips) { emptyList<StaffGroup>() }

        // Precompute per-row horizontal ink pixels that have thin vertical runs
        val staffPixels = filterThinHorizontalRuns(mask, w, h, minHorizRun, maxVertRun)

        for (s in 0 until numStrips) {
            val x0 = marginX + s * stripW
            val x1 = min(w, x0 + stripW)
            val peaks = findStripRowPeaks(staffPixels, w, h, x0, x1)
            stripStaves[s] = StaffPitchMapper.clusterStaffRowCandidates(peaks, h, targetSpace = pageSpace)
        }

        val tracked = buildStripConsensus(stripCenters, stripStaves, pageSpace)
        return PageStaffResult(lineThick, pageSpace, tracked)
    }

    /**
     * Non-destructive staff-line removal: only erases ink pixels along tracked staff lines
     * whose local vertical black run is <= maxEraseRun, leaving noteheads/stems intact.
     */
    fun removeStaffLines(mask: ByteArray, w: Int, h: Int, result: PageStaffResult): ByteArray {
        val out = mask.copyOf()
        val maxErase = max(result.lineThickness + 2, (result.pageStaffSpace * 0.34).roundToInt()).coerceAtMost(12)
        val probeHalf = max(2, result.lineThickness + 1)

        for (staff in result.staves) {
            for (x in 0 until w) {
                val local = staff.staffAtX(x.toDouble())
                for (lineIdx in 0..4) {
                    val yc = local.lineYs[lineIdx].roundToInt()
                    var hitY = -1
                    for (dy in 0..probeHalf) {
                        val yUp = yc - dy
                        if (yUp in 0 until h && mask[yUp * w + x].toInt() != 0) { hitY = yUp; break }
                        val yDn = yc + dy
                        if (yDn in 0 until h && mask[yDn * w + x].toInt() != 0) { hitY = yDn; break }
                    }
                    if (hitY < 0) continue

                    var yTop = hitY
                    while (yTop > 0 && mask[(yTop - 1) * w + x].toInt() != 0) yTop--
                    var yBot = hitY
                    while (yBot + 1 < h && mask[(yBot + 1) * w + x].toInt() != 0) yBot++

                    if (yBot - yTop + 1 <= maxErase) {
                        for (yy in yTop..yBot) out[yy * w + x] = 0
                    }
                }
            }
        }
        return out
    }

    private fun estimatePageStaffMetrics(mask: ByteArray, w: Int, h: Int): Pair<Int, Double> {
        val blackHist = IntArray(20)
        val whiteHist = IntArray((h / 8).coerceIn(24, 180))
        val cols = 64
        val startX = (w * 0.12).roundToInt()
        val endX = (w * 0.88).roundToInt().coerceAtLeast(startX + 1)
        val stepX = max(1, (endX - startX) / cols)

        for (x in startX until endX step stepX) {
            var y = 0
            while (y < h) {
                val v = mask[y * w + x].toInt() != 0
                val y0 = y
                while (y < h && (mask[y * w + x].toInt() != 0) == v) y++
                val len = y - y0
                if (v) {
                    if (len in 1 until blackHist.size) blackHist[len]++
                } else {
                    if (len in 5 until whiteHist.size) whiteHist[len]++
                }
            }
        }

        var lineThick = 2
        var bestBlack = -1
        for (i in 1..8) {
            if (blackHist[i] > bestBlack) { bestBlack = blackHist[i]; lineThick = i }
        }

        var staffSpace = 14
        var bestWhiteScore = -1
        for (i in 6 until whiteHist.size - 1) {
            val smoothed = whiteHist[i - 1] + whiteHist[i] * 2 + whiteHist[i + 1]
            if (smoothed > bestWhiteScore) { bestWhiteScore = smoothed; staffSpace = i }
        }
        return lineThick to staffSpace.toDouble()
    }

    private fun filterThinHorizontalRuns(
        mask: ByteArray,
        w: Int,
        h: Int,
        minHorizRun: Int,
        maxVertRun: Int
    ): ByteArray {
        val out = ByteArray(w * h)
        for (y in 0 until h) {
            val rowOff = y * w
            var x = 0
            while (x < w) {
                if (mask[rowOff + x].toInt() == 0) { x++; continue }
                val x0 = x
                while (x < w && mask[rowOff + x].toInt() != 0) x++
                if (x - x0 >= minHorizRun) {
                    for (px in x0 until x) {
                        var top = y
                        while (top > 0 && y - top <= maxVertRun && mask[(top - 1) * w + px].toInt() != 0) top--
                        var bot = y
                        while (bot + 1 < h && bot - y <= maxVertRun && mask[(bot + 1) * w + px].toInt() != 0) bot++
                        if (bot - top + 1 <= maxVertRun) {
                            out[rowOff + px] = 1
                        }
                    }
                }
            }
        }
        return out
    }

    private fun findStripRowPeaks(staffPixels: ByteArray, w: Int, h: Int, x0: Int, x1: Int): List<Double> {
        val stripW = (x1 - x0).coerceAtLeast(1)
        val minCount = stripW * 0.28
        val counts = IntArray(h)
        for (y in 0 until h) {
            var c = 0
            val off = y * w
            for (x in x0 until x1) if (staffPixels[off + x].toInt() != 0) c++
            counts[y] = c
        }
        val peaks = mutableListOf<Double>()
        for (y in 1 until h - 1) {
            if (counts[y] >= minCount && counts[y] >= counts[y - 1] && counts[y] >= counts[y + 1]) {
                peaks.add(y.toDouble())
            }
        }
        return peaks
    }

    private fun buildStripConsensus(
        stripCenters: DoubleArray,
        stripStaves: Array<List<StaffGroup>>,
        pageSpace: Double
    ): List<TrackedStaffGroup> {
        val numStrips = stripCenters.size
        data class Entry(val stripIdx: Int, val group: StaffGroup, var used: Boolean = false)
        val all = mutableListOf<Entry>()
        for (s in 0 until numStrips) {
            for (g in stripStaves[s]) all.add(Entry(s, g))
        }
        all.sortBy { it.group.lineYs[2] }

        val result = mutableListOf<TrackedStaffGroup>()
        for (seed in all) {
            if (seed.used) continue
            val seedMid = seed.group.lineYs[2]
            val cluster = mutableMapOf<Int, StaffGroup>()
            cluster[seed.stripIdx] = seed.group
            seed.used = true

            // Match one group per remaining strip nearest in vertical band (allows up to ~2.5*S page skew)
            for (cand in all) {
                if (cand.used || cluster.containsKey(cand.stripIdx)) continue
                if (abs(cand.group.lineYs[2] - seedMid) <= pageSpace * 2.4 &&
                    abs(cand.group.staffSpace - seed.group.staffSpace) <= pageSpace * 0.35
                ) {
                    cluster[cand.stripIdx] = cand.group
                    cand.used = true
                }
            }
            if (cluster.size < 2) continue

            val sortedStrips = cluster.keys.sorted()
            val xs = DoubleArray(sortedStrips.size) { stripCenters[sortedStrips[it]] }
            val lineMatrix = Array(sortedStrips.size) { idx -> cluster[sortedStrips[idx]]!!.lineYs.copyOf() }
            val medLines = DoubleArray(5) { line ->
                val vals = DoubleArray(sortedStrips.size) { lineMatrix[it][line] }.sorted()
                vals[vals.size / 2]
            }
            val avgSpace = (medLines[4] - medLines[0]) / 4.0
            val base = StaffGroup(medLines, avgSpace)
            if (result.none { abs(it.baseStaff.lineYs[2] - base.lineYs[2]) < pageSpace * 3.0 }) {
                result.add(TrackedStaffGroup(base, xs, lineMatrix))
            }
        }
        return result.sortedBy { it.baseStaff.topY }
    }
}
