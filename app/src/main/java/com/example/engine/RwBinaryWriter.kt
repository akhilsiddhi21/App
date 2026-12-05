package com.example.engine

import com.example.data.model.ValidationReport
import com.example.data.model.WheelPivotInfo
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

const val RW_VERSION_GTASA = 0x1803FFFF

private const val RW_STRUCT = 0x0001
private const val RW_STRING = 0x0002
private const val RW_EXTENSION = 0x0003
private const val RW_TEXTURE = 0x0006
private const val RW_MATERIAL = 0x0007
private const val RW_MATERIAL_LIST = 0x0008
private const val RW_FRAME_LIST = 0x000E
private const val RW_GEOMETRY = 0x000F
private const val RW_CLUMP = 0x0010
private const val RW_ATOMIC = 0x0014
private const val RW_TEXTURE_NATIVE = 0x0015
private const val RW_TEX_DICTIONARY = 0x0016
private const val RW_GEOMETRY_LIST = 0x001A
private const val RW_BIN_MESH_PLG = 0x050E
private const val RW_FRAME_NAME = 0x0253F2FE

private const val RP_GEOM_POSITIONS = 0x00000002
private const val RP_GEOM_TEXTURED = 0x00000004
private const val RP_GEOM_PRELIT = 0x00000008
private const val RP_GEOM_NORMALS = 0x00000010
private const val RP_GEOM_LIGHT = 0x00000020
private const val RP_GEOM_MODULATE_COLOR = 0x00000040

data class RwFrameDef(
    val name: String,
    val x: Float,
    val y: Float,
    val z: Float,
    val parentIndex: Int
)

data class RwMaterialDef(
    val name: String,
    val r: Int = 255,
    val g: Int = 255,
    val b: Int = 255,
    val a: Int = 255,
    val textureName: String? = null
)

data class RwMeshPart(
    val frameName: String,
    val vertices: FloatArray, // x,y,z packed
    val normals: FloatArray,  // nx,ny,nz packed
    val uvs: FloatArray,      // u,v packed
    val triangles: IntArray   // v1,v2,v3,matId packed
) {
    val vertexCount: Int get() = vertices.size / 3
    val triangleCount: Int get() = triangles.size / 4
}

data class TxdEntry(
    val name: String,
    val width: Int,
    val height: Int,
    val compression: String, // "DXT1" or "RGBA32"
    val mipmaps: List<ByteArray>
)

/**
 * Pure Kotlin RenderWare 0x1803FFFF binary stream writer & round-trip validator for DFF + TXD.
 */
object RwBinaryWriter {

    fun writeDff(
        frames: List<RwFrameDef>,
        parts: List<RwMeshPart>,
        materials: List<RwMaterialDef>
    ): ByteArray {
        val frameIndexByName = frames.mapIndexed { idx, f -> f.name to idx }.toMap()

        // 1. Frame List
        val frameStruct = LeBuffer().apply {
            writeUInt(frames.size)
            for (f in frames) {
                // Identity 3x3 rotation matrix
                writeFloat(1f); writeFloat(0f); writeFloat(0f)
                writeFloat(0f); writeFloat(1f); writeFloat(0f)
                writeFloat(0f); writeFloat(0f); writeFloat(1f)
                writeFloat(f.x); writeFloat(f.y); writeFloat(f.z)
                writeInt(f.parentIndex)
                writeUInt(3)
            }
        }.toByteArray()

        val frameListPayload = ByteArrayOutputStream().apply {
            write(packChunk(RW_STRUCT, frameStruct))
            for (f in frames) {
                val frameNameChunk = packChunk(RW_FRAME_NAME, f.name.toByteArray(Charsets.US_ASCII))
                write(packChunk(RW_EXTENSION, frameNameChunk))
            }
        }.toByteArray()
        val frameListChunk = packChunk(RW_FRAME_LIST, frameListPayload)

        // 2. Geometry List + Atomics
        val geomListPayload = ByteArrayOutputStream().apply {
            write(packChunk(RW_STRUCT, LeBuffer().apply { writeUInt(parts.size) }.toByteArray()))
        }
        val atomicsOut = ByteArrayOutputStream()

        parts.forEachIndexed { geomIdx, part ->
            val numVerts = part.vertexCount
            val numTris = part.triangleCount
            val flags = RP_GEOM_POSITIONS or
                RP_GEOM_TEXTURED or
                RP_GEOM_PRELIT or
                RP_GEOM_NORMALS or
                RP_GEOM_LIGHT or
                RP_GEOM_MODULATE_COLOR

            val geomStruct = LeBuffer().apply {
                writeUInt(flags)
                writeUInt(numTris)
                writeUInt(numVerts)
                writeUInt(1) // morphTargets

                // Prelit white RGBA
                repeat(numVerts) {
                    writeByte(255); writeByte(255); writeByte(255); writeByte(255)
                }

                // UVs (Bitmap/D3D9 top-down V convention matching TXD row order)
                for (i in 0 until numVerts) {
                    writeFloat(part.uvs[i * 2])
                    writeFloat(part.uvs[i * 2 + 1])
                }

                // Triangles: RenderWare order (v2, v1, matId, v3)
                for (t in 0 until numTris) {
                    val base = t * 4
                    val v1 = part.triangles[base]
                    val v2 = part.triangles[base + 1]
                    val v3 = part.triangles[base + 2]
                    val matId = part.triangles[base + 3]
                    writeUShort(v2)
                    writeUShort(v1)
                    writeUShort(matId)
                    writeUShort(v3)
                }

                // Bounding sphere + MorphTarget
                val (cx, cy, cz, radius) = computeBoundingSphere(part.vertices)
                writeFloat(cx); writeFloat(cy); writeFloat(cz); writeFloat(radius)
                writeUInt(if (numVerts > 0) 1 else 0)
                writeUInt(if (numVerts > 0) 1 else 0)
                for (v in part.vertices) writeFloat(v)
                for (n in part.normals) writeFloat(n)
            }.toByteArray()

            // Material List
            val matListStruct = LeBuffer().apply {
                writeUInt(materials.size)
                repeat(materials.size) { writeInt(-1) }
            }.toByteArray()
            val matListPayload = ByteArrayOutputStream().apply {
                write(packChunk(RW_STRUCT, matListStruct))
                for (mat in materials) {
                    val isTextured = if (mat.textureName != null) 1 else 0
                    val matStruct = LeBuffer().apply {
                        writeUInt(0)
                        writeByte(mat.r); writeByte(mat.g); writeByte(mat.b); writeByte(mat.a)
                        writeUInt(1)
                        writeUInt(isTextured)
                        writeFloat(1.0f) // ambient
                        writeFloat(0.35f) // specular
                        writeFloat(1.0f) // diffuse
                    }.toByteArray()
                    val matPayload = ByteArrayOutputStream().apply {
                        write(packChunk(RW_STRUCT, matStruct))
                        if (mat.textureName != null) {
                            val texStruct = LeBuffer().apply {
                                writeUShort(0x1106)
                                writeByte(1)
                                writeByte(0)
                            }.toByteArray()
                            val texPayload = ByteArrayOutputStream().apply {
                                write(packChunk(RW_STRUCT, texStruct))
                                write(packRwString(mat.textureName.take(31)))
                                write(packRwString(""))
                                write(packChunk(RW_EXTENSION, ByteArray(0)))
                            }.toByteArray()
                            write(packChunk(RW_TEXTURE, texPayload))
                        }
                        write(packChunk(RW_EXTENSION, ByteArray(0)))
                    }.toByteArray()
                    write(packChunk(RW_MATERIAL, matPayload))
                }
            }.toByteArray()

            // BinMesh PLG
            val splits = sortedMapOf<Int, MutableList<Int>>()
            for (t in 0 until numTris) {
                val base = t * 4
                val list = splits.getOrPut(part.triangles[base + 3]) { mutableListOf() }
                list.add(part.triangles[base])
                list.add(part.triangles[base + 1])
                list.add(part.triangles[base + 2])
            }
            val totalIndices = splits.values.sumOf { it.size }
            val binMesh = LeBuffer().apply {
                writeUInt(0) // triangle list
                writeUInt(splits.size)
                writeUInt(totalIndices)
                for ((matId, idxs) in splits) {
                    writeUInt(idxs.size)
                    writeUInt(matId)
                    for (idx in idxs) writeUInt(idx)
                }
            }.toByteArray()

            val geomPayload = ByteArrayOutputStream().apply {
                write(packChunk(RW_STRUCT, geomStruct))
                write(packChunk(RW_MATERIAL_LIST, matListPayload))
                write(packChunk(RW_EXTENSION, packChunk(RW_BIN_MESH_PLG, binMesh)))
            }.toByteArray()
            geomListPayload.write(packChunk(RW_GEOMETRY, geomPayload))

            val frameIdx = frameIndexByName[part.frameName] ?: 1
            val atomicStruct = LeBuffer().apply {
                writeUInt(frameIdx)
                writeUInt(geomIdx)
                writeUInt(0x05) // collision + render
                writeUInt(0)
            }.toByteArray()
            val atomicPayload = ByteArrayOutputStream().apply {
                write(packChunk(RW_STRUCT, atomicStruct))
                write(packChunk(RW_EXTENSION, ByteArray(0)))
            }.toByteArray()
            atomicsOut.write(packChunk(RW_ATOMIC, atomicPayload))
        }

        val clumpStruct = LeBuffer().apply {
            writeUInt(parts.size)
            writeUInt(0)
            writeUInt(0)
        }.toByteArray()

        val clumpPayload = ByteArrayOutputStream().apply {
            write(packChunk(RW_STRUCT, clumpStruct))
            write(frameListChunk)
            write(packChunk(RW_GEOMETRY_LIST, geomListPayload.toByteArray()))
            write(atomicsOut.toByteArray())
            write(packChunk(RW_EXTENSION, ByteArray(0)))
        }.toByteArray()

        return packChunk(RW_CLUMP, clumpPayload)
    }

    fun writeTxd(entries: List<TxdEntry>): ByteArray {
        val txdPayload = ByteArrayOutputStream().apply {
            val header = LeBuffer().apply {
                writeUShort(entries.size)
                writeUShort(2) // D3D9 deviceId
            }.toByteArray()
            write(packChunk(RW_STRUCT, header))

            for (entry in entries) {
                val isDxt1 = entry.compression.equals("DXT1", ignoreCase = true)
                val mipCount = max(1, entry.mipmaps.size)
                val mipFlag = if (mipCount > 1) 0x2000 else 0
                val rasterFormat = (if (isDxt1) 0x0200 else 0x0500) or mipFlag
                val depth = if (isDxt1) 16 else 32
                val compFlags = if (isDxt1) 0x08 else 0x01

                val texStruct = LeBuffer().apply {
                    writeUInt(9) // D3D9
                    writeUInt(0x00011106)
                    writeFixed32(entry.name)
                    writeFixed32("")
                    writeUInt(rasterFormat)
                    if (isDxt1) {
                        writeBytes("DXT1".toByteArray(Charsets.US_ASCII))
                    } else {
                        writeUInt(21) // D3DFMT_A8R8G8B8
                    }
                    writeUShort(entry.width)
                    writeUShort(entry.height)
                    writeByte(depth)
                    writeByte(mipCount)
                    writeByte(4) // rasterType
                    writeByte(compFlags)

                    for (mip in entry.mipmaps) {
                        writeUInt(mip.size)
                        writeBytes(mip)
                    }
                }.toByteArray()

                val nativePayload = ByteArrayOutputStream().apply {
                    write(packChunk(RW_STRUCT, texStruct))
                    write(packChunk(RW_EXTENSION, ByteArray(0)))
                }.toByteArray()
                write(packChunk(RW_TEXTURE_NATIVE, nativePayload))
            }

            write(packChunk(RW_EXTENSION, ByteArray(0)))
        }.toByteArray()

        return packChunk(RW_TEX_DICTIONARY, txdPayload)
    }

    fun validateGeneratedPair(
        dffBytes: ByteArray,
        txdBytes: ByteArray,
        extraWarnings: List<String> = emptyList()
    ): ValidationReport {
        val warnings = extraWarnings.toMutableList()
        val errors = mutableListOf<String>()

        val dffBuf = ByteBuffer.wrap(dffBytes).order(ByteOrder.LITTLE_ENDIAN)
        val rootType = dffBuf.int
        val rootSize = dffBuf.int
        val dffVer = dffBuf.int
        if (rootType != RW_CLUMP) {
            errors.add("Invalid DFF root chunk.")
        }
        if (dffVer != RW_VERSION_GTASA) {
            errors.add("Unexpected DFF RW version.")
        }

        val frames = mutableListOf<RwFrameDef>()
        var totalTris = 0
        val texNamesInDff = linkedSetOf<String>()

        val clumpEnd = minOf(12 + rootSize, dffBytes.size)
        var pos = 12
        while (pos + 12 <= clumpEnd) {
            val secType = dffBuf.getInt(pos)
            val secSize = dffBuf.getInt(pos + 4)
            val pStart = pos + 12
            val pEnd = minOf(pStart + secSize, clumpEnd)

            when (secType) {
                RW_FRAME_LIST -> {
                    var extIdx = 0
                    var sPos = pStart
                    while (sPos + 12 <= pEnd) {
                        val subType = dffBuf.getInt(sPos)
                        val subSize = dffBuf.getInt(sPos + 4)
                        val sStart = sPos + 12
                        val sEnd = minOf(sStart + subSize, pEnd)
                        if (subType == RW_STRUCT && sEnd - sStart >= 4) {
                            val count = dffBuf.getInt(sStart)
                            var off = sStart + 4
                            repeat(count) { idx ->
                                if (off + 56 <= sEnd) {
                                    val x = dffBuf.getFloat(off + 36)
                                    val y = dffBuf.getFloat(off + 40)
                                    val z = dffBuf.getFloat(off + 44)
                                    val parent = dffBuf.getInt(off + 48)
                                    frames.add(RwFrameDef("frame_$idx", x, y, z, parent))
                                    off += 56
                                }
                            }
                        } else if (subType == RW_EXTENSION) {
                            var ePos = sStart
                            while (ePos + 12 <= sEnd) {
                                val eType = dffBuf.getInt(ePos)
                                val eSize = dffBuf.getInt(ePos + 4)
                                val eStart = ePos + 12
                                val eEnd = minOf(eStart + eSize, sEnd)
                                if (eType == RW_FRAME_NAME && extIdx < frames.size) {
                                    val name = String(dffBytes, eStart, eEnd - eStart, Charsets.US_ASCII)
                                        .substringBefore('\u0000')
                                    frames[extIdx] = frames[extIdx].copy(name = name)
                                }
                                ePos = eEnd
                            }
                            extIdx++
                        }
                        sPos = sEnd
                    }
                }

                RW_GEOMETRY_LIST -> {
                    var gPos = pStart
                    while (gPos + 12 <= pEnd) {
                        val gType = dffBuf.getInt(gPos)
                        val gSize = dffBuf.getInt(gPos + 4)
                        val gStart = gPos + 12
                        val gEnd = minOf(gStart + gSize, pEnd)
                        if (gType == RW_GEOMETRY) {
                            var gsPos = gStart
                            while (gsPos + 12 <= gEnd) {
                                val subType = dffBuf.getInt(gsPos)
                                val subSize = dffBuf.getInt(gsPos + 4)
                                val sStart = gsPos + 12
                                val sEnd = minOf(sStart + subSize, gEnd)
                                if (subType == RW_STRUCT && sEnd - sStart >= 16) {
                                    totalTris += dffBuf.getInt(sStart + 4)
                                } else if (subType == RW_MATERIAL_LIST) {
                                    var mPos = sStart
                                    while (mPos + 12 <= sEnd) {
                                        val mType = dffBuf.getInt(mPos)
                                        val mSize = dffBuf.getInt(mPos + 4)
                                        val mStart = mPos + 12
                                        val mEnd = minOf(mStart + mSize, sEnd)
                                        if (mType == RW_MATERIAL) {
                                            var msPos = mStart
                                            while (msPos + 12 <= mEnd) {
                                                val msType = dffBuf.getInt(msPos)
                                                val msSize = dffBuf.getInt(msPos + 4)
                                                val msStart = msPos + 12
                                                val msEnd = minOf(msStart + msSize, mEnd)
                                                if (msType == RW_TEXTURE) {
                                                    var tPos = msStart
                                                    while (tPos + 12 <= msEnd) {
                                                        val tType = dffBuf.getInt(tPos)
                                                        val tSize = dffBuf.getInt(tPos + 4)
                                                        val tStart = tPos + 12
                                                        val tEnd = minOf(tStart + tSize, msEnd)
                                                        if (tType == RW_STRING) {
                                                            val tName = String(dffBytes, tStart, tEnd - tStart, Charsets.US_ASCII)
                                                                .substringBefore('\u0000')
                                                            if (tName.isNotBlank()) texNamesInDff.add(tName)
                                                            break
                                                        }
                                                        tPos = tEnd
                                                    }
                                                }
                                                msPos = msEnd
                                            }
                                        }
                                        mPos = mEnd
                                    }
                                }
                                gsPos = sEnd
                            }
                        }
                        gPos = gEnd
                    }
                }
            }
            pos = pEnd
        }

        // Parse TXD
        val txdBuf = ByteBuffer.wrap(txdBytes).order(ByteOrder.LITTLE_ENDIAN)
        val txdType = txdBuf.int
        val txdSize = txdBuf.int
        val txdVer = txdBuf.int
        if (txdType != RW_TEX_DICTIONARY || txdVer != RW_VERSION_GTASA) {
            errors.add("Invalid TXD header or RW version.")
        }

        val texSizes = linkedMapOf<String, String>()
        val texFormats = linkedMapOf<String, String>()
        var maxTexDim = 0
        val txdEnd = minOf(12 + txdSize, txdBytes.size)
        var tPos = 12
        while (tPos + 12 <= txdEnd) {
            val subType = txdBuf.getInt(tPos)
            val subSize = txdBuf.getInt(tPos + 4)
            val subStart = tPos + 12
            val subEnd = minOf(subStart + subSize, txdEnd)
            if (subType == RW_TEXTURE_NATIVE) {
                var sPos = subStart
                while (sPos + 12 <= subEnd) {
                    val innerType = txdBuf.getInt(sPos)
                    val innerSize = txdBuf.getInt(sPos + 4)
                    val innerStart = sPos + 12
                    val innerEnd = minOf(innerStart + innerSize, subEnd)
                    if (innerType == RW_STRUCT && innerSize >= 88) {
                        val name = String(txdBytes, innerStart + 8, 32, Charsets.US_ASCII)
                            .substringBefore('\u0000')
                        val fourcc = String(txdBytes, innerStart + 76, 4, Charsets.US_ASCII)
                        val w = txdBuf.getShort(innerStart + 80).toInt() and 0xFFFF
                        val h = txdBuf.getShort(innerStart + 82).toInt() and 0xFFFF
                        maxTexDim = max(maxTexDim, max(w, h))
                        texSizes[name] = "${w}x${h}"
                        texFormats[name] = if (fourcc == "DXT1" || fourcc == "DXT5") fourcc else "RGBA32"
                    }
                    sPos = innerEnd
                }
            }
            tPos = subEnd
        }

        val frameNames = frames.map { it.name }
        val required = listOf(
            "chassis",
            "wheel_lf_dummy",
            "wheel_rf_dummy",
            "wheel_lb_dummy",
            "wheel_rb_dummy",
            "bonnet_dummy",
            "boot_dummy",
            "door_lf_dummy",
            "door_rf_dummy",
            "bumper_f_dummy",
            "bumper_r_dummy"
        )
        val missing = required.filter { it !in frameNames }
        if (missing.isNotEmpty()) {
            errors.add("Missing GTA SA frames: ${missing.joinToString()}")
        }
        if (totalTris >= 12000) {
            errors.add("Triangle count $totalTris exceeds 12,000 limit.")
        }

        val wheelPivots = frames
            .filter { it.name.startsWith("wheel_") }
            .map { WheelPivotInfo(it.name, it.x, it.y, it.z) }

        return ValidationReport(
            passed = errors.isEmpty(),
            rwVersion = "0x1803FFFF",
            triangleCount = totalTris,
            maxTriangles = 12000,
            materialCount = max(1, texNamesInDff.size),
            maxMaterials = 5,
            textureCount = texSizes.size,
            maxTextureDimension = maxTexDim,
            textureSizes = texSizes,
            textureFormats = texFormats,
            frameNames = frameNames,
            missingFrames = missing,
            wheelPivots = wheelPivots,
            dffSizeBytes = dffBytes.size.toLong(),
            txdSizeBytes = txdBytes.size.toLong(),
            warnings = warnings,
            errors = errors
        )
    }

    private fun packChunk(sectionType: Int, payload: ByteArray): ByteArray {
        val buf = ByteBuffer.allocate(12 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(sectionType)
        buf.putInt(payload.size)
        buf.putInt(RW_VERSION_GTASA)
        buf.put(payload)
        return buf.array()
    }

    private fun packRwString(text: String): ByteArray {
        val raw = text.toByteArray(Charsets.US_ASCII) + byteArrayOf(0)
        val pad = (4 - (raw.size % 4)) % 4
        return packChunk(RW_STRING, raw + ByteArray(pad))
    }

    private fun computeBoundingSphere(verts: FloatArray): FloatArray {
        if (verts.isEmpty()) return floatArrayOf(0f, 0f, 0f, 1f)
        var minX = Float.POSITIVE_INFINITY; var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY; var maxZ = Float.NEGATIVE_INFINITY
        var i = 0
        while (i + 2 < verts.size) {
            val x = verts[i]; val y = verts[i + 1]; val z = verts[i + 2]
            if (x < minX) minX = x; if (x > maxX) maxX = x
            if (y < minY) minY = y; if (y > maxY) maxY = y
            if (z < minZ) minZ = z; if (z > maxZ) maxZ = z
            i += 3
        }
        val cx = (minX + maxX) * 0.5f
        val cy = (minY + maxY) * 0.5f
        val cz = (minZ + maxZ) * 0.5f
        var maxR2 = 0.0025f
        i = 0
        while (i + 2 < verts.size) {
            val dx = verts[i] - cx
            val dy = verts[i + 1] - cy
            val dz = verts[i + 2] - cz
            val d2 = dx * dx + dy * dy + dz * dz
            if (d2 > maxR2) maxR2 = d2
            i += 3
        }
        return floatArrayOf(cx, cy, cz, sqrt(maxR2))
    }

    private class LeBuffer {
        private val out = ByteArrayOutputStream()
        private val tmp4 = ByteArray(4)

        fun writeByte(v: Int) = out.write(v and 0xFF)
        fun writeBytes(bytes: ByteArray) = out.write(bytes)

        fun writeUShort(v: Int) {
            out.write(v and 0xFF)
            out.write((v shr 8) and 0xFF)
        }

        fun writeInt(v: Int) = writeUInt(v)

        fun writeUInt(v: Int) {
            tmp4[0] = (v and 0xFF).toByte()
            tmp4[1] = ((v shr 8) and 0xFF).toByte()
            tmp4[2] = ((v shr 16) and 0xFF).toByte()
            tmp4[3] = ((v shr 24) and 0xFF).toByte()
            out.write(tmp4)
        }

        fun writeFloat(f: Float) = writeInt(java.lang.Float.floatToIntBits(f))

        fun writeFixed32(text: String) {
            val raw = text.toByteArray(Charsets.US_ASCII)
            val count = minOf(31, raw.size)
            out.write(raw, 0, count)
            repeat(32 - count) { out.write(0) }
        }

        fun toByteArray(): ByteArray = out.toByteArray()
    }
}
