package com.example.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Builds a GTA San Andreas RenderWare car mesh (Y+ forward, Z+ up, X+ right)
 * directly from a CarPhotoBlueprint extracted from the user's photo(s), with
 * 24-station silhouette lofting, wheel-arch cutouts, projective photo UVs,
 * and full GTA SA part splitting (<12k tris).
 */
object ProceduralCarMeshBuilder {

    data class BuiltCarModel(
        val frames: List<RwFrameDef>,
        val parts: List<RwMeshPart>,
        val materials: List<RwMaterialDef>
    )

    private class MeshAccumulator(private val frameName: String) {
        private val verts = mutableListOf<Float>()
        private val norms = mutableListOf<Float>()
        private val uvs = mutableListOf<Float>()
        private val tris = mutableListOf<Int>()

        fun addQuadUv(
            p0: FloatArray, uv0: FloatArray,
            p1: FloatArray, uv1: FloatArray,
            p2: FloatArray, uv2: FloatArray,
            p3: FloatArray, uv3: FloatArray,
            matId: Int = 0
        ) {
            val base = verts.size / 3
            val nx = (p1[1] - p0[1]) * (p2[2] - p0[2]) - (p1[2] - p0[2]) * (p2[1] - p0[1])
            val ny = (p1[2] - p0[2]) * (p2[0] - p0[0]) - (p1[0] - p0[0]) * (p2[2] - p0[2])
            val nz = (p1[0] - p0[0]) * (p2[1] - p0[1]) - (p1[1] - p0[1]) * (p2[0] - p0[0])
            val len = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-5f)
            val ux = nx / len; val uy = ny / len; val uz = nz / len

            val pts = arrayOf(p0, p1, p2, p3)
            val tcs = arrayOf(uv0, uv1, uv2, uv3)
            for (i in 0..3) {
                verts.add(pts[i][0]); verts.add(pts[i][1]); verts.add(pts[i][2])
                norms.add(ux); norms.add(uy); norms.add(uz)
                uvs.add(tcs[i][0]); uvs.add(tcs[i][1])
            }
            tris.add(base); tris.add(base + 1); tris.add(base + 2); tris.add(matId)
            tris.add(base); tris.add(base + 2); tris.add(base + 3); tris.add(matId)
        }

        fun addQuad(
            p0: FloatArray, p1: FloatArray, p2: FloatArray, p3: FloatArray,
            u0: Float, v0: Float, u1: Float, v1: Float,
            matId: Int = 0
        ) {
            addQuadUv(
                p0, floatArrayOf(u0, v0),
                p1, floatArrayOf(u1, v0),
                p2, floatArrayOf(u1, v1),
                p3, floatArrayOf(u0, v1),
                matId
            )
        }

        fun addTri(
            p0: FloatArray, p1: FloatArray, p2: FloatArray,
            uv0: FloatArray, uv1: FloatArray, uv2: FloatArray,
            matId: Int = 0
        ) {
            val base = verts.size / 3
            val nx = (p1[1] - p0[1]) * (p2[2] - p0[2]) - (p1[2] - p0[2]) * (p2[1] - p0[1])
            val ny = (p1[2] - p0[2]) * (p2[0] - p0[0]) - (p1[0] - p0[0]) * (p2[2] - p0[2])
            val nz = (p1[0] - p0[0]) * (p2[1] - p0[1]) - (p1[1] - p0[1]) * (p2[0] - p0[0])
            val len = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-5f)
            val ux = nx / len; val uy = ny / len; val uz = nz / len

            val pts = arrayOf(p0, p1, p2)
            val tcs = arrayOf(uv0, uv1, uv2)
            for (i in 0..2) {
                verts.add(pts[i][0]); verts.add(pts[i][1]); verts.add(pts[i][2])
                norms.add(ux); norms.add(uy); norms.add(uz)
                uvs.add(tcs[i][0]); uvs.add(tcs[i][1])
            }
            tris.add(base); tris.add(base + 1); tris.add(base + 2); tris.add(matId)
        }

        fun addBox(
            minX: Float, maxX: Float,
            minY: Float, maxY: Float,
            minZ: Float, maxZ: Float,
            u0: Float, v0: Float, u1: Float, v1: Float,
            matId: Int = 0,
            frontSlopeDrop: Float = 0f,
            rearSlopeDrop: Float = 0f,
            roofTaperX: Float = 0f
        ) {
            val tMinX = minX + roofTaperX
            val tMaxX = maxX - roofTaperX
            val fz = maxZ - frontSlopeDrop
            val rz = maxZ - rearSlopeDrop

            val b00 = floatArrayOf(minX, minY, minZ)
            val b10 = floatArrayOf(maxX, minY, minZ)
            val b11 = floatArrayOf(maxX, maxY, minZ)
            val b01 = floatArrayOf(minX, maxY, minZ)

            val t00 = floatArrayOf(tMinX, minY, rz)
            val t10 = floatArrayOf(tMaxX, minY, rz)
            val t11 = floatArrayOf(tMaxX, maxY, fz)
            val t01 = floatArrayOf(tMinX, maxY, fz)

            addQuad(t00, t10, t11, t01, u0, v0, u1, v1, matId)
            addQuad(b01, b11, b10, b00, u0, v0, u1, v1, matId)
            addQuad(b01, t01, t11, b11, u0, v0, u1, v1, matId)
            addQuad(b10, t10, t00, b00, u0, v0, u1, v1, matId)
            addQuad(b00, t00, t01, b01, u0, v0, u1, v1, matId)
            addQuad(b11, t11, t10, b10, u0, v0, u1, v1, matId)
        }

        fun build(): RwMeshPart = RwMeshPart(
            frameName = frameName,
            vertices = verts.toFloatArray(),
            normals = norms.toFloatArray(),
            uvs = uvs.toFloatArray(),
            triangles = tris.toIntArray()
        )
    }

    fun build(blueprint: CarPhotoBlueprint): BuiltCarModel {
        val n = blueprint.topProfile.size
        val len = blueprint.totalLengthMeters
        val halfL = len * 0.5f
        val halfW = blueprint.halfWidthMeters
        val totalH = blueprint.totalHeightMeters
        val baseZ = -totalH * 0.44f

        val wheelR = (blueprint.wheelRadiusFrac * totalH).coerceIn(0.27f, 0.48f)
        val rearAxleY = -halfL + blueprint.rearAxleFrac * len
        val frontAxleY = -halfL + blueprint.frontAxleFrac * len
        val wheelZ = baseZ + wheelR - 0.02f
        val trackX = halfW * 0.87f

        // Compute per-station 3D cross-section coordinates from the photo silhouette
        val ys = FloatArray(n)
        val zBot = FloatArray(n)
        val zWaist = FloatArray(n)
        val zTop = FloatArray(n)
        val hwBot = FloatArray(n)
        val hwWaist = FloatArray(n)
        val hwTop = FloatArray(n)

        val maxTopFrac = blueprint.topProfile.maxOrNull() ?: 1f
        val cabinThreshold = maxTopFrac * 0.72f

        for (s in 0 until n) {
            val u = s.toFloat() / (n - 1).toFloat()
            ys[s] = -halfL + u * len

            val rawBot = baseZ + blueprint.botProfile[s] * totalH
            val rawTop = baseZ + blueprint.topProfile[s] * totalH
            val rawWaist = baseZ + blueprint.waistProfile[s] * totalH

            // Carve smooth wheel arch clearance on lower side skirt near both axles
            val distRear = abs(ys[s] - rearAxleY)
            val distFront = abs(ys[s] - frontAxleY)
            val archR = wheelR * 1.10f
            val archLift = max(
                if (distRear < archR) sqrt(max(0f, archR * archR - distRear * distRear)) else 0f,
                if (distFront < archR) sqrt(max(0f, archR * archR - distFront * distFront)) else 0f
            )

            zBot[s] = max(rawBot, if (archLift > 0.02f) wheelZ + archLift * 0.72f - wheelR * 0.25f else rawBot)
            zTop[s] = max(zBot[s] + 0.20f, rawTop)
            zWaist[s] = rawWaist.coerceIn(zBot[s] + 0.12f, zTop[s] - 0.04f)

            val wScale = blueprint.widthProfile[s]
            hwBot[s] = halfW * wScale * 0.94f
            hwWaist[s] = halfW * wScale * 0.98f
            val isCabin = blueprint.topProfile[s] >= cabinThreshold
            hwTop[s] = hwWaist[s] * if (isCabin) blueprint.cabinWidthRatio else 0.90f
        }

        // Locate cabin bounds dynamically from silhouette for hood/boot/door pivot dummies
        var cabinStartIdx = (n * 0.25f).toInt()
        var cabinEndIdx = (n * 0.70f).toInt()
        val firstHigh = (0 until n).firstOrNull { blueprint.topProfile[it] >= cabinThreshold }
        val lastHigh = (0 until n).lastOrNull { blueprint.topProfile[it] >= cabinThreshold }
        if (firstHigh != null && lastHigh != null && lastHigh > firstHigh) {
            cabinStartIdx = firstHigh.coerceIn(2, n - 5)
            cabinEndIdx = lastHigh.coerceIn(cabinStartIdx + 2, n - 3)
        }
        val cabinBackY = ys[cabinStartIdx]
        val cabinFrontY = ys[cabinEndIdx]
        val hoodZ = zTop[cabinEndIdx.coerceAtMost(n - 2)]
        val bootZ = zTop[cabinStartIdx.coerceAtLeast(1)]
        val doorMidZ = (zBot[n / 2] + zWaist[n / 2]) * 0.5f

        val frames = listOf(
            RwFrameDef("chassis_dummy", 0f, 0f, 0f, -1),
            RwFrameDef("chassis", 0f, 0f, 0f, 0),
            RwFrameDef("wheel_lf_dummy", -trackX, frontAxleY, wheelZ, 0),
            RwFrameDef("wheel_rf_dummy", trackX, frontAxleY, wheelZ, 0),
            RwFrameDef("wheel_lb_dummy", -trackX, rearAxleY, wheelZ, 0),
            RwFrameDef("wheel_rb_dummy", trackX, rearAxleY, wheelZ, 0),
            RwFrameDef("bonnet_dummy", 0f, cabinFrontY, hoodZ * 0.75f, 0),
            RwFrameDef("bonnet_ok", 0f, 0f, 0f, 6),
            RwFrameDef("bonnet_dam", 0f, 0f, 0f, 6),
            RwFrameDef("boot_dummy", 0f, cabinBackY, bootZ * 0.75f, 0),
            RwFrameDef("boot_ok", 0f, 0f, 0f, 9),
            RwFrameDef("boot_dam", 0f, 0f, 0f, 9),
            RwFrameDef("door_lf_dummy", -halfW * 0.96f, cabinFrontY - 0.10f, doorMidZ, 0),
            RwFrameDef("door_lf_ok", 0f, 0f, 0f, 12),
            RwFrameDef("door_lf_dam", 0f, 0f, 0f, 12),
            RwFrameDef("door_rf_dummy", halfW * 0.96f, cabinFrontY - 0.10f, doorMidZ, 0),
            RwFrameDef("door_rf_ok", 0f, 0f, 0f, 15),
            RwFrameDef("door_rf_dam", 0f, 0f, 0f, 15),
            RwFrameDef("bumper_f_dummy", 0f, halfL - 0.12f, zBot[n - 1] + 0.16f, 0),
            RwFrameDef("bumper_f_ok", 0f, 0f, 0f, 18),
            RwFrameDef("bumper_f_dam", 0f, 0f, 0f, 18),
            RwFrameDef("bumper_r_dummy", 0f, -halfL + 0.12f, zBot[0] + 0.16f, 0),
            RwFrameDef("bumper_r_ok", 0f, 0f, 0f, 21),
            RwFrameDef("bumper_r_dam", 0f, 0f, 0f, 21),
            RwFrameDef("headlights", 0f, halfL, zBot[n - 1] + 0.28f, 0),
            RwFrameDef("taillights", 0f, -halfL, zBot[0] + 0.30f, 0),
            RwFrameDef("exhaust", halfW * 0.45f, -halfL, zBot[0] + 0.06f, 0),
            RwFrameDef("ped_frontseat", -halfW * 0.40f, (cabinBackY + cabinFrontY) * 0.5f, doorMidZ, 0)
        )

        val parts = mutableListOf<RwMeshPart>()

        // 1. Reconstructed 24-Station Chassis with Projective Photo Side UVs!
        val chassis = MeshAccumulator("chassis").apply {
            for (s in 0 until n - 1) {
                val u0 = 0.01f + (s.toFloat() / (n - 1).toFloat()) * 0.98f
                val u1 = 0.01f + ((s + 1).toFloat() / (n - 1).toFloat()) * 0.98f

                val spanA = (zTop[s] - zBot[s]).coerceAtLeast(0.05f)
                val spanB = (zTop[s + 1] - zBot[s + 1]).coerceAtLeast(0.05f)

                val vTopA = 0.015f
                val vTopB = 0.015f
                val vWaistA = 0.015f + ((zTop[s] - zWaist[s]) / spanA) * 0.47f
                val vWaistB = 0.015f + ((zTop[s + 1] - zWaist[s + 1]) / spanB) * 0.47f
                val vBotA = 0.485f
                val vBotB = 0.485f

                // Left Side Lower (-X)
                addQuadUv(
                    floatArrayOf(-hwBot[s], ys[s], zBot[s]), floatArrayOf(u0, vBotA),
                    floatArrayOf(-hwWaist[s], ys[s], zWaist[s]), floatArrayOf(u0, vWaistA),
                    floatArrayOf(-hwWaist[s + 1], ys[s + 1], zWaist[s + 1]), floatArrayOf(u1, vWaistB),
                    floatArrayOf(-hwBot[s + 1], ys[s + 1], zBot[s + 1]), floatArrayOf(u1, vBotB),
                    matId = 0
                )
                // Left Side Upper / Cabin (-X)
                addQuadUv(
                    floatArrayOf(-hwWaist[s], ys[s], zWaist[s]), floatArrayOf(u0, vWaistA),
                    floatArrayOf(-hwTop[s], ys[s], zTop[s]), floatArrayOf(u0, vTopA),
                    floatArrayOf(-hwTop[s + 1], ys[s + 1], zTop[s + 1]), floatArrayOf(u1, vTopB),
                    floatArrayOf(-hwWaist[s + 1], ys[s + 1], zWaist[s + 1]), floatArrayOf(u1, vWaistB),
                    matId = 0
                )

                // Right Side Lower (+X)
                addQuadUv(
                    floatArrayOf(hwBot[s + 1], ys[s + 1], zBot[s + 1]), floatArrayOf(u1, vBotB),
                    floatArrayOf(hwWaist[s + 1], ys[s + 1], zWaist[s + 1]), floatArrayOf(u1, vWaistB),
                    floatArrayOf(hwWaist[s], ys[s], zWaist[s]), floatArrayOf(u0, vWaistA),
                    floatArrayOf(hwBot[s], ys[s], zBot[s]), floatArrayOf(u0, vBotA),
                    matId = 0
                )
                // Right Side Upper / Cabin (+X)
                addQuadUv(
                    floatArrayOf(hwWaist[s + 1], ys[s + 1], zWaist[s + 1]), floatArrayOf(u1, vWaistB),
                    floatArrayOf(hwTop[s + 1], ys[s + 1], zTop[s + 1]), floatArrayOf(u1, vTopB),
                    floatArrayOf(hwTop[s], ys[s], zTop[s]), floatArrayOf(u0, vTopA),
                    floatArrayOf(hwWaist[s], ys[s], zWaist[s]), floatArrayOf(u0, vWaistA),
                    matId = 0
                )

                // Top Deck (Hood, Windshield, Roof, Rear Glass, Trunk)
                val isWindshieldOrRearGlass = (abs(zTop[s + 1] - zTop[s]) > 0.08f) &&
                    (blueprint.topProfile[s] >= cabinThreshold * 0.88f || blueprint.topProfile[s + 1] >= cabinThreshold * 0.88f)
                val topU0 = if (isWindshieldOrRearGlass) 0.77f else 0.52f
                val topV0 = if (isWindshieldOrRearGlass) 0.77f else 0.52f
                val topU1 = if (isWindshieldOrRearGlass) 0.97f else 0.73f
                val topV1 = if (isWindshieldOrRearGlass) 0.97f else 0.73f

                addQuad(
                    floatArrayOf(-hwTop[s], ys[s], zTop[s]),
                    floatArrayOf(hwTop[s], ys[s], zTop[s]),
                    floatArrayOf(hwTop[s + 1], ys[s + 1], zTop[s + 1]),
                    floatArrayOf(-hwTop[s + 1], ys[s + 1], zTop[s + 1]),
                    topU0, topV0, topU1, topV1,
                    matId = if (isWindshieldOrRearGlass) 2 else 0
                )

                // Dark Underbody Floor
                addQuad(
                    floatArrayOf(-hwBot[s + 1], ys[s + 1], zBot[s + 1]),
                    floatArrayOf(hwBot[s + 1], ys[s + 1], zBot[s + 1]),
                    floatArrayOf(hwBot[s], ys[s], zBot[s]),
                    floatArrayOf(-hwBot[s], ys[s], zBot[s]),
                    0.02f, 0.52f, 0.08f, 0.58f,
                    matId = 1
                )
            }

            // Rear Fascia Cap (s = 0 -> Bottom-Right BL UV tile 0.50..0.75, 0.75..1.0)
            addQuadUv(
                floatArrayOf(hwBot[0], ys[0], zBot[0]), floatArrayOf(0.51f, 0.99f),
                floatArrayOf(hwWaist[0], ys[0], zWaist[0]), floatArrayOf(0.51f, 0.82f),
                floatArrayOf(-hwWaist[0], ys[0], zWaist[0]), floatArrayOf(0.74f, 0.82f),
                floatArrayOf(-hwBot[0], ys[0], zBot[0]), floatArrayOf(0.74f, 0.99f),
                matId = 0
            )
            addQuadUv(
                floatArrayOf(hwWaist[0], ys[0], zWaist[0]), floatArrayOf(0.51f, 0.82f),
                floatArrayOf(hwTop[0], ys[0], zTop[0]), floatArrayOf(0.55f, 0.76f),
                floatArrayOf(-hwTop[0], ys[0], zTop[0]), floatArrayOf(0.70f, 0.76f),
                floatArrayOf(-hwWaist[0], ys[0], zWaist[0]), floatArrayOf(0.74f, 0.82f),
                matId = 0
            )

            // Front Fascia Cap (s = n-1 -> Bottom-Right TR UV tile 0.75..1.0, 0.50..0.75)
            val fIdx = n - 1
            addQuadUv(
                floatArrayOf(-hwBot[fIdx], ys[fIdx], zBot[fIdx]), floatArrayOf(0.76f, 0.74f),
                floatArrayOf(-hwWaist[fIdx], ys[fIdx], zWaist[fIdx]), floatArrayOf(0.76f, 0.58f),
                floatArrayOf(hwWaist[fIdx], ys[fIdx], zWaist[fIdx]), floatArrayOf(0.99f, 0.58f),
                floatArrayOf(hwBot[fIdx], ys[fIdx], zBot[fIdx]), floatArrayOf(0.99f, 0.74f),
                matId = 0
            )
            addQuadUv(
                floatArrayOf(-hwWaist[fIdx], ys[fIdx], zWaist[fIdx]), floatArrayOf(0.76f, 0.58f),
                floatArrayOf(-hwTop[fIdx], ys[fIdx], zTop[fIdx]), floatArrayOf(0.79f, 0.51f),
                floatArrayOf(hwTop[fIdx], ys[fIdx], zTop[fIdx]), floatArrayOf(0.96f, 0.51f),
                floatArrayOf(hwWaist[fIdx], ys[fIdx], zWaist[fIdx]), floatArrayOf(0.99f, 0.58f),
                matId = 0
            )

            // Side Mirrors anchored dynamically to cabin front pillar height
            val mirrorZ = zWaist[cabinEndIdx] + 0.04f
            addBox(-halfW - 0.11f, -halfW + 0.02f, cabinFrontY - 0.16f, cabinFrontY, mirrorZ, mirrorZ + 0.09f, 0.54f, 0.54f, 0.70f, 0.70f, matId = 0)
            addBox(halfW - 0.02f, halfW + 0.11f, cabinFrontY - 0.16f, cabinFrontY, mirrorZ, mirrorZ + 0.09f, 0.54f, 0.54f, 0.70f, 0.70f, matId = 0)
        }
        parts.add(chassis.build())

        // 2. Sculpted 20-segment Wheel on wheel_rf_dummy mapped to extracted photo wheel rim!
        parts.add(buildWheelMesh("wheel_rf_dummy", radius = wheelR, width = (halfW * 0.25f).coerceIn(0.21f, 0.30f), matId = 1))

        // 3. Dynamic Split Parts matching the reconstructed silhouette
        val hoodLen = ((halfL * 0.92f) - cabinFrontY).coerceIn(0.45f, 1.55f)
        parts.add(buildPanelPart("bonnet_ok", -halfW * 0.76f, halfW * 0.76f, 0f, hoodLen, -0.02f, 0.04f, frontDrop = 0.10f, dent = 0f))
        parts.add(buildPanelPart("bonnet_dam", -halfW * 0.76f, halfW * 0.76f, 0f, hoodLen, -0.02f, 0.04f, frontDrop = 0.10f, dent = 0.06f))

        val trunkLen = (cabinBackY - (-halfL * 0.92f)).coerceIn(0.28f, 1.25f)
        parts.add(buildPanelPart("boot_ok", -halfW * 0.74f, halfW * 0.74f, -trunkLen, 0f, -0.02f, 0.04f, rearDrop = 0.08f, dent = 0f))
        parts.add(buildPanelPart("boot_dam", -halfW * 0.74f, halfW * 0.74f, -trunkLen, 0f, -0.02f, 0.04f, rearDrop = 0.08f, dent = 0.06f))

        val doorLen = (cabinFrontY - cabinBackY).coerceIn(0.75f, 1.45f)
        parts.add(buildPanelPart("door_lf_ok", -0.05f, 0.02f, -doorLen * 0.82f, 0.05f, -0.22f, 0.22f, dent = 0f))
        parts.add(buildPanelPart("door_lf_dam", -0.05f, 0.02f, -doorLen * 0.82f, 0.05f, -0.22f, 0.22f, dent = 0.06f))
        parts.add(buildPanelPart("door_rf_ok", -0.02f, 0.05f, -doorLen * 0.82f, 0.05f, -0.22f, 0.22f, dent = 0f))
        parts.add(buildPanelPart("door_rf_dam", -0.02f, 0.05f, -doorLen * 0.82f, 0.05f, -0.22f, 0.22f, dent = 0.06f))

        parts.add(buildPanelPart("bumper_f_ok", -halfW * 0.86f, halfW * 0.86f, -0.06f, 0.12f, -0.14f, 0.08f, frontDrop = 0.03f, dent = 0f, u0 = 0.77f, v0 = 0.56f, u1 = 0.97f, v1 = 0.72f))
        parts.add(buildPanelPart("bumper_f_dam", -halfW * 0.86f, halfW * 0.86f, -0.06f, 0.12f, -0.14f, 0.08f, frontDrop = 0.03f, dent = 0.08f, u0 = 0.77f, v0 = 0.56f, u1 = 0.97f, v1 = 0.72f))
        parts.add(buildPanelPart("bumper_r_ok", -halfW * 0.86f, halfW * 0.86f, -0.12f, 0.06f, -0.14f, 0.08f, rearDrop = 0.03f, dent = 0f, u0 = 0.52f, v0 = 0.82f, u1 = 0.72f, v1 = 0.97f))
        parts.add(buildPanelPart("bumper_r_dam", -halfW * 0.86f, halfW * 0.86f, -0.12f, 0.06f, -0.14f, 0.08f, rearDrop = 0.03f, dent = 0.08f, u0 = 0.52f, v0 = 0.82f, u1 = 0.72f, v1 = 0.97f))

        val materials = listOf(
            RwMaterialDef(name = "vehicle_body", textureName = "car_body_diff"),
            RwMaterialDef(name = "vehicle_wheels", textureName = "car_body_diff"),
            RwMaterialDef(name = "vehicle_glass", r = 215, g = 232, b = 248, a = 195, textureName = "car_body_diff")
        )

        return BuiltCarModel(frames = frames, parts = parts, materials = materials)
    }

    private fun buildPanelPart(
        frameName: String,
        minX: Float, maxX: Float,
        minY: Float, maxY: Float,
        minZ: Float, maxZ: Float,
        frontDrop: Float = 0f,
        rearDrop: Float = 0f,
        dent: Float = 0f,
        u0: Float = 0.53f,
        v0: Float = 0.53f,
        u1: Float = 0.72f,
        v1: Float = 0.72f
    ): RwMeshPart {
        return MeshAccumulator(frameName).apply {
            addBox(
                minX, maxX,
                minY, maxY,
                minZ, maxZ - dent,
                u0, v0, u1, v1,
                matId = 0,
                frontSlopeDrop = frontDrop,
                rearSlopeDrop = rearDrop,
                roofTaperX = 0.02f
            )
        }.build()
    }

    private fun buildWheelMesh(frameName: String, radius: Float, width: Float, matId: Int): RwMeshPart {
        val acc = MeshAccumulator(frameName)
        val segs = 20
        val halfW = width * 0.5f

        for (i in 0 until segs) {
            val a0 = (2.0 * PI * i / segs).toFloat()
            val a1 = (2.0 * PI * (i + 1) / segs).toFloat()
            val y0 = cos(a0) * radius
            val z0 = sin(a0) * radius
            val y1 = cos(a1) * radius
            val z1 = sin(a1) * radius

            val l0 = floatArrayOf(-halfW, y0, z0)
            val l1 = floatArrayOf(-halfW, y1, z1)
            val r0 = floatArrayOf(halfW, y0, z0)
            val r1 = floatArrayOf(halfW, y1, z1)

            // Tire rubber tread
            acc.addQuad(l0, r0, r1, l1, 0.02f, 0.52f, 0.08f, 0.58f, matId)

            // Outer wheel cap mapped directly to extracted wheel circle centered at UV (0.25, 0.75)
            val cR = floatArrayOf(halfW - 0.015f, 0f, 0f)
            val u0 = 0.25f + 0.21f * cos(a0)
            val v0 = 0.75f - 0.21f * sin(a0)
            val u1 = 0.25f + 0.21f * cos(a1)
            val v1 = 0.75f - 0.21f * sin(a1)
            acc.addTri(cR, r0, r1, floatArrayOf(0.25f, 0.75f), floatArrayOf(u0, v0), floatArrayOf(u1, v1), matId)

            val cL = floatArrayOf(-halfW + 0.015f, 0f, 0f)
            acc.addTri(cL, l1, l0, floatArrayOf(0.25f, 0.75f), floatArrayOf(u1, v1), floatArrayOf(u0, v0), matId)
        }
        return acc.build()
    }
}
