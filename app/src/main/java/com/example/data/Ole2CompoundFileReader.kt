package com.example.data

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure-Kotlin OLE2 Compound File Binary (CFB) container reader for legacy
 * Microsoft Office 97-2003 documents (.doc, .xls, .ppt).
 */
internal class Ole2CompoundFile private constructor(
    private val raw: ByteArray,
    private val sectorSize: Int,
    private val miniSectorSize: Int,
    private val miniCutoffSize: Int,
    private val fat: IntArray,
    private val miniFat: IntArray,
    private val miniStream: ByteArray,
    private val entries: Map<String, DirectoryEntry>
) {

    data class DirectoryEntry(
        val name: String,
        val objectType: Int,
        val startSector: Int,
        val size: Long
    )

    fun hasStream(name: String): Boolean = entries.containsKey(name.lowercase())

    fun readStream(vararg candidateNames: String): ByteArray? {
        for (candidate in candidateNames) {
            val entry = entries[candidate.lowercase()] ?: continue
            if (entry.objectType != 2 || entry.size <= 0L) continue
            return if (entry.size < miniCutoffSize && miniStream.isNotEmpty()) {
                readChain(
                    source = miniStream,
                    unitSize = miniSectorSize,
                    table = miniFat,
                    startSector = entry.startSector,
                    expectedSize = entry.size.toInt().coerceAtMost(MAX_STREAM_BYTES),
                    isSectorBacked = false
                )
            } else {
                readChain(
                    source = raw,
                    unitSize = sectorSize,
                    table = fat,
                    startSector = entry.startSector,
                    expectedSize = entry.size.toInt().coerceAtMost(MAX_STREAM_BYTES),
                    isSectorBacked = true
                )
            }
        }
        return null
    }

    private fun readChain(
        source: ByteArray,
        unitSize: Int,
        table: IntArray,
        startSector: Int,
        expectedSize: Int,
        isSectorBacked: Boolean
    ): ByteArray {
        if (startSector < 0 || expectedSize <= 0) return ByteArray(0)
        val out = ByteArrayOutputStream(expectedSize.coerceAtMost(1024 * 1024))
        val visited = HashSet<Int>()
        var sector = startSector
        var remaining = expectedSize
        val maxHops = (source.size / unitSize.coerceAtLeast(1)) + 8

        while (sector >= 0 && remaining > 0 && visited.size < maxHops && visited.add(sector)) {
            val offset = if (isSectorBacked) (sector + 1) * unitSize else sector * unitSize
            if (offset < 0 || offset >= source.size) break
            val available = (source.size - offset).coerceAtLeast(0)
            val toRead = minOf(unitSize, remaining, available)
            if (toRead <= 0) break
            out.write(source, offset, toRead)
            remaining -= toRead
            sector = if (sector in table.indices) table[sector] else END_OF_CHAIN
        }
        return out.toByteArray()
    }

    companion object {
        private const val END_OF_CHAIN = -2
        private const val FREE_SECTOR = -1
        private const val MAX_STREAM_BYTES = 24 * 1024 * 1024
        private val MAGIC = byteArrayOf(
            0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte(),
            0xA1.toByte(), 0xB1.toByte(), 0x1A.toByte(), 0xE1.toByte()
        )

        fun isOle2(bytes: ByteArray): Boolean {
            if (bytes.size < 512) return false
            for (i in MAGIC.indices) {
                if (bytes[i] != MAGIC[i]) return false
            }
            return true
        }

        fun parse(bytes: ByteArray): Ole2CompoundFile? {
            if (!isOle2(bytes)) return null
            return runCatching {
                val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                val sectorShift = buf.getShort(30).toInt() and 0xFFFF
                val miniSectorShift = buf.getShort(32).toInt() and 0xFFFF
                if (sectorShift !in 9..12 || miniSectorShift !in 5..8) return null
                val sectorSize = 1 shl sectorShift
                val miniSectorSize = 1 shl miniSectorShift

                val dirSectorCount = buf.getInt(40)
                val fatSectorCount = buf.getInt(44)
                val firstDirSector = buf.getInt(48)
                val miniCutoffSize = buf.getInt(56).takeIf { it > 0 } ?: 4096
                val firstMiniFatSector = buf.getInt(60)
                val miniFatSectorCount = buf.getInt(64).coerceAtLeast(0)
                val firstDifatSector = buf.getInt(68)
                val difatSectorCount = buf.getInt(72).coerceAtLeast(0)

                val fatSectorIds = ArrayList<Int>(fatSectorCount.coerceIn(0, 8192))
                for (i in 0 until 109) {
                    val secId = buf.getInt(76 + i * 4)
                    if (secId >= 0) fatSectorIds.add(secId)
                }

                // Follow DIFAT chain if there are more than 109 FAT sectors
                var difatSec = firstDifatSector
                var difatSteps = 0
                val seenDifat = HashSet<Int>()
                val entriesPerDifat = (sectorSize / 4) - 1
                while (difatSec >= 0 && difatSteps < difatSectorCount && seenDifat.add(difatSec)) {
                    val secOff = (difatSec + 1) * sectorSize
                    if (secOff < 0 || secOff + sectorSize > bytes.size) break
                    for (i in 0 until entriesPerDifat) {
                        val fatId = buf.getInt(secOff + i * 4)
                        if (fatId >= 0) fatSectorIds.add(fatId)
                    }
                    difatSec = buf.getInt(secOff + entriesPerDifat * 4)
                    difatSteps++
                }

                val intsPerSector = sectorSize / 4
                val fatList = ArrayList<Int>(fatSectorIds.size * intsPerSector)
                for (fatSecId in fatSectorIds) {
                    val secOff = (fatSecId + 1) * sectorSize
                    if (secOff < 0 || secOff + sectorSize > bytes.size) continue
                    for (i in 0 until intsPerSector) {
                        fatList.add(buf.getInt(secOff + i * 4))
                    }
                }
                val fat = fatList.toIntArray()

                val dirBytes = readRawSectorChain(bytes, sectorSize, fat, firstDirSector, dirSectorCount)
                val dirMap = LinkedHashMap<String, DirectoryEntry>()
                var rootEntry: DirectoryEntry? = null
                val dirCount = dirBytes.size / 128
                val dirBuf = ByteBuffer.wrap(dirBytes).order(ByteOrder.LITTLE_ENDIAN)
                for (idx in 0 until dirCount) {
                    val base = idx * 128
                    val objType = dirBuf.get(base + 66).toInt() and 0xFF
                    if (objType == 0) continue
                    val nameByteLen = (dirBuf.getShort(base + 64).toInt() and 0xFFFF).coerceIn(0, 64)
                    val cleanLen = (nameByteLen - 2).coerceAtLeast(0)
                    val name = if (cleanLen > 0) {
                        String(dirBytes, base, cleanLen, Charsets.UTF_16LE)
                            .trim('\u0000', ' ')
                    } else {
                        ""
                    }
                    val startSec = dirBuf.getInt(base + 116)
                    val lowSize = dirBuf.getInt(base + 120).toLong() and 0xFFFFFFFFL
                    val highSize = if (sectorSize >= 4096) {
                        (dirBuf.getInt(base + 124).toLong() and 0xFFFFFFFFL) shl 32
                    } else {
                        0L
                    }
                    val size = (highSize or lowSize).coerceAtLeast(0L)
                    val entry = DirectoryEntry(name, objType, startSec, size)
                    if (objType == 5 && rootEntry == null) {
                        rootEntry = entry
                    } else if (objType == 2 && name.isNotEmpty()) {
                        dirMap[name.lowercase()] = entry
                    }
                }

                val miniFatBytes = if (firstMiniFatSector >= 0 && miniFatSectorCount > 0) {
                    readRawSectorChain(bytes, sectorSize, fat, firstMiniFatSector, miniFatSectorCount)
                } else {
                    ByteArray(0)
                }
                val miniFatBuf = ByteBuffer.wrap(miniFatBytes).order(ByteOrder.LITTLE_ENDIAN)
                val miniFat = IntArray(miniFatBytes.size / 4) { idx ->
                    miniFatBuf.getInt(idx * 4)
                }

                val miniStream = if (rootEntry != null && rootEntry.startSector >= 0 && rootEntry.size > 0L) {
                    val capped = rootEntry.size.toInt().coerceAtMost(MAX_STREAM_BYTES)
                    val rawMini = readRawSectorChain(bytes, sectorSize, fat, rootEntry.startSector, 0)
                    if (rawMini.size > capped) rawMini.copyOf(capped) else rawMini
                } else {
                    ByteArray(0)
                }

                Ole2CompoundFile(
                    raw = bytes,
                    sectorSize = sectorSize,
                    miniSectorSize = miniSectorSize,
                    miniCutoffSize = miniCutoffSize,
                    fat = fat,
                    miniFat = miniFat,
                    miniStream = miniStream,
                    entries = dirMap
                )
            }.getOrNull()
        }

        private fun readRawSectorChain(
            bytes: ByteArray,
            sectorSize: Int,
            fat: IntArray,
            startSector: Int,
            sectorLimitHint: Int
        ): ByteArray {
            if (startSector < 0) return ByteArray(0)
            val out = ByteArrayOutputStream()
            val seen = HashSet<Int>()
            val maxSectors = (bytes.size / sectorSize).coerceAtLeast(1) + 4
            var sector = startSector
            var count = 0
            while (sector >= 0 && seen.add(sector) && count < maxSectors) {
                val off = (sector + 1) * sectorSize
                if (off < 0 || off >= bytes.size) break
                val len = minOf(sectorSize, bytes.size - off)
                out.write(bytes, off, len)
                count++
                if (sectorLimitHint > 0 && count >= sectorLimitHint * 4) break
                sector = if (sector in fat.indices) fat[sector] else FREE_SECTOR
                if (sector == END_OF_CHAIN) break
            }
            return out.toByteArray()
        }
    }
}
