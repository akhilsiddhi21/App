package com.example.engine

import com.example.data.model.CarPreset
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Generates sculpted, aerodynamic GTA San Andreas car geometry (Y forward, Z up, X right)
 * with curved body profiles, windshield & fastback slopes, flared fenders, side mirrors,
 * spoiler/roof rails, accurate wheel pivots, and _ok / _dam variants under 12k tris.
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

        fun addQuad(
            p0: FloatArray, p1: FloatArray, p2: FloatArray, p3: FloatArray,
            u0: Float, v0: Float, u1: Float, v1: Float,
            matId: Int = 0
        ) {
            val base = verts.size / 3
            val nx = (p1[1] - p0[1]) * (p2[2] - p0[2]) - (p1[2] - p0[2]) * (p2[1] - p0[1])
            val ny = (p1[2] - p0[2]) * (p2[0] - p0[0]) - (p1[0] - p0[0]) * (p2[2] - p0[2])
            val nz = (p1[0] - p0[0]) * (p2[1] - p0[1]) - (p1[1] - p0[1]) * (p2[0] - p0[0])
            val len = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-5f)
            val ux = nx / len; val uy = ny / len; val uz = nz / len

            val pts = arrayOf(p0, p1, p2, p3)
            val texCoords = arrayOf(
                floatArrayOf(u0, v0),
                floatArrayOf(u1, v0),
                floatArrayOf(u1, v1),
                floatArrayOf(u0, v1)
            )
            for (i in 0..3) {
                verts.add(pts[i][0]); verts.add(pts[i][1]); verts.add(pts[i][2])
                norms.add(ux); norms.add(uy); norms.add(uz)
                uvs.add(texCoords[i][0]); uvs.add(texCoords[i][1])
            }
            tris.add(base); tris.add(base + 1); tris.add(base + 2); tris.add(matId)
            tris.add(base); tris.add(base + 2); tris.add(base + 3); tris.add(matId)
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

        /**
         * Connects consecutive 6-point cross-sectional stations along Y to form an aerodynamic car body.
         * Each station defines: (y, bottomZ, waistZ, halfWBottom, halfWWaist)
         */
        fun addLoftedStations(
            stations: List<FloatArray>, // [y, botZ, topZ, hwBot, hwTop]
            u0: Float, v0: Float, u1: Float, v1: Float,
            matId: Int = 0,
            capFront: Boolean = true,
            capRear: Boolean = true
        ) {
            for (i in 0 until stations.size - 1) {
                val a = stations[i]
                val b = stations[i + 1]
                val ay = a[0]; val aBot = a[1]; val aTop = a[2]; val ahwB = a[3]; val ahwT = a[4]
                val by = b[0]; val bBot = b[1]; val bTop = b[2]; val bhwB = b[3]; val bhwT = b[4]

                // Left side (-X)
                addQuad(
                    floatArrayOf(-ahwB, ay, aBot),
                    floatArrayOf(-ahwT, ay, aTop),
                    floatArrayOf(-bhwT, by, bTop),
                    floatArrayOf(-bhwB, by, bBot),
                    u0, v0, u1, v1, matId
                )
                // Right side (+X)
                addQuad(
                    floatArrayOf(bhwB, by, bBot),
                    floatArrayOf(bhwT, by, bTop),
                    floatArrayOf(ahwT, ay, aTop),
                    floatArrayOf(ahwB, ay, aBot),
                    u0, v0, u1, v1, matId
                )
                // Top deck
                addQuad(
                    floatArrayOf(-ahwT, ay, aTop),
                    floatArrayOf(ahwT, ay, aTop),
                    floatArrayOf(bhwT, by, bTop),
                    floatArrayOf(-bhwT, by, bTop),
                    u0, v0, u1, v1, matId
                )
                // Bottom floor
                addQuad(
                    floatArrayOf(-bhwB, by, bBot),
                    floatArrayOf(bhwB, by, bBot),
                    floatArrayOf(ahwB, ay, aBot),
                    floatArrayOf(-ahwB, ay, aBot),
                    u0, v0, u1, v1, matId
                )
            }
            if (capRear && stations.isNotEmpty()) {
                val s = stations.first()
                addQuad(
                    floatArrayOf(s[3], s[0], s[1]),
                    floatArrayOf(s[4], s[0], s[2]),
                    floatArrayOf(-s[4], s[0], s[2]),
                    floatArrayOf(-s[3], s[0], s[1]),
                    u0, v0, u1, v1, matId
                )
            }
            if (capFront && stations.isNotEmpty()) {
                val s = stations.last()
                addQuad(
                    floatArrayOf(-s[3], s[0], s[1]),
                    floatArrayOf(-s[4], s[0], s[2]),
                    floatArrayOf(s[4], s[0], s[2]),
                    floatArrayOf(s[3], s[0], s[1]),
                    u0, v0, u1, v1, matId
                )
            }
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

    private data class PresetDims(
        val halfW: Float,
        val halfL: Float,
        val roofH: Float,
        val cabinBackY: Float,
        val cabinFrontY: Float,
        val wheelR: Float
    )

    fun build(preset: CarPreset, silhouetteHeightScale: Float = 1.0f): BuiltCarModel {
        val dims = when (preset) {
            CarPreset.SEDAN -> PresetDims(0.96f, 2.26f, 0.84f * silhouetteHeightScale, -1.06f, 0.72f, 0.34f)
            CarPreset.COUPE -> PresetDims(0.99f, 2.18f, 0.72f * silhouetteHeightScale, -0.96f, 0.56f, 0.35f)
            CarPreset.SUV -> PresetDims(1.03f, 2.34f, 1.06f * silhouetteHeightScale, -1.68f, 0.78f, 0.40f)
        }
        val halfW = dims.halfW
        val halfL = dims.halfL
        val roofH = dims.roofH
        val cabinBackY = dims.cabinBackY
        val cabinFrontY = dims.cabinFrontY
        val wheelR = dims.wheelR

        val trackX = halfW * 0.86f
        val axleFrontY = halfL * 0.62f
        val axleRearY = -halfL * 0.60f
        val wheelZ = -0.34f
        val waistZ = 0.24f
        val floorZ = -0.33f

        val frames = listOf(
            RwFrameDef("chassis_dummy", 0f, 0f, 0f, -1),
            RwFrameDef("chassis", 0f, 0f, 0f, 0),
            RwFrameDef("wheel_lf_dummy", -trackX, axleFrontY, wheelZ, 0),
            RwFrameDef("wheel_rf_dummy", trackX, axleFrontY, wheelZ, 0),
            RwFrameDef("wheel_lb_dummy", -trackX, axleRearY, wheelZ, 0),
            RwFrameDef("wheel_rb_dummy", trackX, axleRearY, wheelZ, 0),
            RwFrameDef("bonnet_dummy", 0f, cabinFrontY, waistZ, 0),
            RwFrameDef("bonnet_ok", 0f, 0f, 0f, 6),
            RwFrameDef("bonnet_dam", 0f, 0f, 0f, 6),
            RwFrameDef("boot_dummy", 0f, cabinBackY, waistZ, 0),
            RwFrameDef("boot_ok", 0f, 0f, 0f, 9),
            RwFrameDef("boot_dam", 0f, 0f, 0f, 9),
            RwFrameDef("door_lf_dummy", -halfW, 0.55f, 0.0f, 0),
            RwFrameDef("door_lf_ok", 0f, 0f, 0f, 12),
            RwFrameDef("door_lf_dam", 0f, 0f, 0f, 12),
            RwFrameDef("door_rf_dummy", halfW, 0.55f, 0.0f, 0),
            RwFrameDef("door_rf_ok", 0f, 0f, 0f, 15),
            RwFrameDef("door_rf_dam", 0f, 0f, 0f, 15),
            RwFrameDef("bumper_f_dummy", 0f, halfL - 0.10f, -0.14f, 0),
            RwFrameDef("bumper_f_ok", 0f, 0f, 0f, 18),
            RwFrameDef("bumper_f_dam", 0f, 0f, 0f, 18),
            RwFrameDef("bumper_r_dummy", 0f, -halfL + 0.10f, -0.12f, 0),
            RwFrameDef("bumper_r_ok", 0f, 0f, 0f, 21),
            RwFrameDef("bumper_r_dam", 0f, 0f, 0f, 21),
            RwFrameDef("headlights", 0f, halfL, 0.05f, 0),
            RwFrameDef("taillights", 0f, -halfL, 0.10f, 0),
            RwFrameDef("exhaust", 0.45f, -halfL, -0.30f, 0),
            RwFrameDef("ped_frontseat", -0.40f, 0.05f, 0.02f, 0)
        )

        val parts = mutableListOf<RwMeshPart>()

        // 1. Sculpted Aerodynamic Chassis
        val chassis = MeshAccumulator("chassis").apply {
            // Sculpted lower body loft along Y (tapered nose & tail + wide fenders)
            addLoftedStations(
                stations = listOf(
                    floatArrayOf(-halfL * 0.90f, floorZ + 0.05f, waistZ - 0.02f, halfW * 0.84f, halfW * 0.80f),
                    floatArrayOf(axleRearY, floorZ, waistZ + 0.03f, halfW * 0.95f, halfW * 0.92f),
                    floatArrayOf(-0.20f, floorZ - 0.02f, waistZ + 0.01f, halfW * 0.92f, halfW * 0.90f),
                    floatArrayOf(axleFrontY, floorZ, waistZ + 0.02f, halfW * 0.95f, halfW * 0.91f),
                    floatArrayOf(halfL * 0.90f, floorZ + 0.04f, waistZ - 0.10f, halfW * 0.82f, halfW * 0.78f)
                ),
                u0 = 0.04f, v0 = 0.04f, u1 = 0.46f, v1 = 0.46f,
                matId = 0
            )

            // Greenhouse Cabin (Windshield slope -> Roof -> Rear window slope)
            val glassBottomZ = waistZ + 0.01f
            val roofPeakY1 = cabinBackY + 0.36f
            val roofPeakY2 = cabinFrontY - 0.48f
            addLoftedStations(
                stations = listOf(
                    floatArrayOf(cabinBackY, glassBottomZ, glassBottomZ + 0.06f, halfW * 0.86f, halfW * 0.82f),
                    floatArrayOf(roofPeakY1, glassBottomZ, roofH - 0.02f, halfW * 0.84f, halfW * 0.68f),
                    floatArrayOf(roofPeakY2, glassBottomZ, roofH, halfW * 0.84f, halfW * 0.68f),
                    floatArrayOf(cabinFrontY, glassBottomZ, glassBottomZ + 0.04f, halfW * 0.86f, halfW * 0.82f)
                ),
                u0 = 0.52f, v0 = 0.52f, u1 = 0.72f, v1 = 0.72f,
                matId = 2
            )

            // Painted Roof Skin Cap (UV top-right bodywork)
            addBox(
                -halfW * 0.68f, halfW * 0.68f,
                roofPeakY1, roofPeakY2,
                roofH - 0.03f, roofH + 0.025f,
                0.54f, 0.05f, 0.95f, 0.45f,
                matId = 0,
                roofTaperX = 0.03f
            )

            // Side Mirrors (Left & Right)
            addBox(-halfW - 0.12f, -halfW + 0.02f, cabinFrontY - 0.20f, cabinFrontY - 0.04f, waistZ + 0.04f, waistZ + 0.14f, 0.06f, 0.06f, 0.30f, 0.30f, matId = 0)
            addBox(halfW - 0.02f, halfW + 0.12f, cabinFrontY - 0.20f, cabinFrontY - 0.04f, waistZ + 0.04f, waistZ + 0.14f, 0.06f, 0.06f, 0.30f, 0.30f, matId = 0)

            // Side Skirts (Dark carbon trim)
            addBox(-halfW * 0.96f, -halfW * 0.86f, axleRearY + 0.38f, axleFrontY - 0.38f, floorZ - 0.03f, floorZ + 0.07f, 0.52f, 0.77f, 0.72f, 0.96f, matId = 0)
            addBox(halfW * 0.86f, halfW * 0.96f, axleRearY + 0.38f, axleFrontY - 0.38f, floorZ - 0.03f, floorZ + 0.07f, 0.52f, 0.77f, 0.72f, 0.96f, matId = 0)

            // Coupe Sport Rear Wing Spoiler or SUV Roof Rails
            if (preset == CarPreset.COUPE) {
                addBox(-halfW * 0.76f, halfW * 0.76f, -halfL * 0.88f, -halfL * 0.72f, waistZ + 0.14f, waistZ + 0.20f, 0.54f, 0.05f, 0.95f, 0.45f, matId = 0)
                addBox(-halfW * 0.52f, -halfW * 0.44f, -halfL * 0.82f, -halfL * 0.75f, waistZ, waistZ + 0.14f, 0.52f, 0.77f, 0.72f, 0.96f, matId = 0)
                addBox(halfW * 0.44f, halfW * 0.52f, -halfL * 0.82f, -halfL * 0.75f, waistZ, waistZ + 0.14f, 0.52f, 0.77f, 0.72f, 0.96f, matId = 0)
            } else if (preset == CarPreset.SUV) {
                addBox(-halfW * 0.60f, -halfW * 0.54f, roofPeakY1 + 0.05f, roofPeakY2 - 0.05f, roofH + 0.02f, roofH + 0.07f, 0.52f, 0.77f, 0.72f, 0.96f, matId = 0)
                addBox(halfW * 0.54f, halfW * 0.60f, roofPeakY1 + 0.05f, roofPeakY2 - 0.05f, roofH + 0.02f, roofH + 0.07f, 0.52f, 0.77f, 0.72f, 0.96f, matId = 0)
            }

            // Headlight lenses (+Y front)
            addBox(-halfW * 0.80f, -halfW * 0.44f, halfL * 0.87f, halfL * 0.92f, -0.02f, 0.12f, 0.77f, 0.52f, 0.96f, 0.72f, matId = 0)
            addBox(halfW * 0.44f, halfW * 0.80f, halfL * 0.87f, halfL * 0.92f, -0.02f, 0.12f, 0.77f, 0.52f, 0.96f, 0.72f, matId = 0)

            // Front honeycomb grille
            addBox(-halfW * 0.40f, halfW * 0.40f, halfL * 0.88f, halfL * 0.92f, -0.10f, 0.10f, 0.52f, 0.77f, 0.72f, 0.96f, matId = 0)

            // LED Taillight lenses (-Y rear)
            addBox(-halfW * 0.82f, -halfW * 0.42f, -halfL * 0.92f, -halfL * 0.87f, 0.02f, 0.17f, 0.77f, 0.77f, 0.96f, 0.96f, matId = 0)
            addBox(halfW * 0.42f, halfW * 0.82f, -halfL * 0.92f, -halfL * 0.87f, 0.02f, 0.17f, 0.77f, 0.77f, 0.96f, 0.96f, matId = 0)

            // Dual Exhaust Tips (-Y rear)
            addBox(-0.52f, -0.40f, -halfL * 0.94f, -halfL * 0.84f, floorZ + 0.02f, floorZ + 0.10f, 0.52f, 0.77f, 0.72f, 0.96f, matId = 1)
            addBox(0.40f, 0.52f, -halfL * 0.94f, -halfL * 0.84f, floorZ + 0.02f, floorZ + 0.10f, 0.52f, 0.77f, 0.72f, 0.96f, matId = 1)
        }
        parts.add(chassis.build())

        // 2. Sculpted 18-segment Wheel on wheel_rf_dummy
        parts.add(buildWheelMesh("wheel_rf_dummy", radius = wheelR, width = 0.25f, matId = 1))

        // 3. Bonnet (ok & dam)
        val hoodLen = (halfL * 0.89f) - cabinFrontY
        parts.add(buildPanelPart("bonnet_ok", -halfW * 0.80f, halfW * 0.80f, 0f, hoodLen, -0.02f, 0.05f, frontDrop = 0.15f, dent = 0f))
        parts.add(buildPanelPart("bonnet_dam", -halfW * 0.80f, halfW * 0.80f, 0f, hoodLen, -0.02f, 0.05f, frontDrop = 0.15f, dent = 0.07f))

        // 4. Boot (ok & dam)
        val trunkLen = cabinBackY - (-halfL * 0.89f)
        parts.add(buildPanelPart("boot_ok", -halfW * 0.78f, halfW * 0.78f, -trunkLen, 0f, -0.02f, 0.05f, rearDrop = 0.09f, dent = 0f))
        parts.add(buildPanelPart("boot_dam", -halfW * 0.78f, halfW * 0.78f, -trunkLen, 0f, -0.02f, 0.05f, rearDrop = 0.09f, dent = 0.06f))

        // 5. Doors (lf & rf, ok & dam)
        parts.add(buildPanelPart("door_lf_ok", -0.06f, 0.02f, -1.12f, 0.0f, -0.28f, 0.24f, dent = 0f))
        parts.add(buildPanelPart("door_lf_dam", -0.06f, 0.02f, -1.12f, 0.0f, -0.28f, 0.24f, dent = 0.06f))
        parts.add(buildPanelPart("door_rf_ok", -0.02f, 0.06f, -1.12f, 0.0f, -0.28f, 0.24f, dent = 0f))
        parts.add(buildPanelPart("door_rf_dam", -0.02f, 0.06f, -1.12f, 0.0f, -0.28f, 0.24f, dent = 0.06f))

        // 6. Sculpted Front & Rear Bumpers (ok & dam)
        parts.add(buildPanelPart("bumper_f_ok", -halfW * 0.90f, halfW * 0.90f, -0.08f, 0.16f, -0.18f, 0.09f, frontDrop = 0.04f, dent = 0f))
        parts.add(buildPanelPart("bumper_f_dam", -halfW * 0.90f, halfW * 0.90f, -0.08f, 0.16f, -0.18f, 0.09f, frontDrop = 0.04f, dent = 0.08f))
        parts.add(buildPanelPart("bumper_r_ok", -halfW * 0.90f, halfW * 0.90f, -0.16f, 0.08f, -0.18f, 0.09f, rearDrop = 0.04f, dent = 0f))
        parts.add(buildPanelPart("bumper_r_dam", -halfW * 0.90f, halfW * 0.90f, -0.16f, 0.08f, -0.18f, 0.09f, rearDrop = 0.04f, dent = 0.08f))

        val materials = listOf(
            RwMaterialDef(name = "vehicle_body", textureName = "car_body_diff"),
            RwMaterialDef(name = "vehicle_wheels", textureName = "car_body_diff"),
            RwMaterialDef(name = "vehicle_glass", r = 210, g = 228, b = 244, a = 195, textureName = "car_body_diff")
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
        dent: Float = 0f
    ): RwMeshPart {
        return MeshAccumulator(frameName).apply {
            addBox(
                minX, maxX,
                minY, maxY,
                minZ, maxZ - dent,
                0.54f, 0.05f, 0.95f, 0.45f,
                matId = 0,
                frontSlopeDrop = frontDrop,
                rearSlopeDrop = rearDrop,
                roofTaperX = 0.03f
            )
        }.build()
    }

    private fun buildWheelMesh(frameName: String, radius: Float, width: Float, matId: Int): RwMeshPart {
        val acc = MeshAccumulator(frameName)
        val segs = 18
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

            // Outer tire tread (bottom-left dark rubber border)
            acc.addQuad(l0, r0, r1, l1, 0.02f, 0.52f, 0.08f, 0.58f, matId)

            // Outer right cap mapped to 5-spoke alloy rim + tire sidewall centered at UV (0.25, 0.75)
            val cR = floatArrayOf(halfW - 0.02f, 0f, 0f)
            val u0 = 0.25f + 0.21f * cos(a0)
            val v0 = 0.75f + 0.21f * sin(a0)
            val u1 = 0.25f + 0.21f * cos(a1)
            val v1 = 0.75f + 0.21f * sin(a1)
            acc.addTri(cR, r0, r1, floatArrayOf(0.25f, 0.75f), floatArrayOf(u0, v0), floatArrayOf(u1, v1), matId)

            // Inner left cap
            val cL = floatArrayOf(-halfW + 0.02f, 0f, 0f)
            acc.addTri(cL, l1, l0, floatArrayOf(0.25f, 0.75f), floatArrayOf(u1, v1), floatArrayOf(u0, v0), matId)
        }
        return acc.build()
    }
}
