package com.example.ui.components

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.ViewInAr
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.engine.RwFrameDef
import com.example.engine.RwMeshPart
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

data class PreviewModel3D(
    val frames: List<RwFrameDef>,
    val parts: List<RwMeshPart>,
    val bodyColorArgb: Int,
    val texturePreviewPixels: IntArray? = null,
    val texturePreviewSize: Int = 128,
    val subtitle: String = "Drag to orbit 360° • GTA SA Y+ Forward / Z+ Up"
)

private data class ProjectedTri(
    val x0: Float, val y0: Float,
    val x1: Float, val y1: Float,
    val x2: Float, val y2: Float,
    val depth: Float,
    val fillColor: Color
)

@Composable
fun Car3DPreviewCanvas(
    preview: PreviewModel3D,
    modifier: Modifier = Modifier
) {
    var yaw by remember { mutableFloatStateOf(0.72f) }
    var pitch by remember { mutableFloatStateOf(0.28f) }
    var showWireframe by remember { mutableStateOf(false) }
    var showPivots by remember { mutableStateOf(true) }

    val worldOffsets = remember(preview.frames) {
        val offsets = Array(preview.frames.size) { FloatArray(3) }
        for (i in preview.frames.indices) {
            val f = preview.frames[i]
            val px = if (f.parentIndex in preview.frames.indices) offsets[f.parentIndex][0] else 0f
            val py = if (f.parentIndex in preview.frames.indices) offsets[f.parentIndex][1] else 0f
            val pz = if (f.parentIndex in preview.frames.indices) offsets[f.parentIndex][2] else 0f
            offsets[i][0] = px + f.x
            offsets[i][1] = py + f.y
            offsets[i][2] = pz + f.z
        }
        offsets
    }
    val frameIndexByName = remember(preview.frames) {
        preview.frames.mapIndexed { idx, f -> f.name to idx }.toMap()
    }

    val renderInstances = remember(preview.parts, preview.frames) {
        val list = mutableListOf<Pair<FloatArray, RwMeshPart>>()
        var wheelPart: RwMeshPart? = null
        for (part in preview.parts) {
            if (part.frameName.endsWith("_dam")) continue
            if (part.frameName == "wheel_rf_dummy") {
                wheelPart = part
            } else {
                val idx = frameIndexByName[part.frameName] ?: 0
                val offset = worldOffsets.getOrElse(idx) { floatArrayOf(0f, 0f, 0f) }
                list.add(offset to part)
            }
        }
        if (wheelPart != null) {
            for (wName in listOf("wheel_lf_dummy", "wheel_rf_dummy", "wheel_lb_dummy", "wheel_rb_dummy")) {
                val idx = frameIndexByName[wName]
                if (idx != null) {
                    list.add(worldOffsets[idx] to wheelPart)
                }
            }
        }
        list
    }

    val wheelDummyPositions = remember(preview.frames) {
        listOf("wheel_lf_dummy", "wheel_rf_dummy", "wheel_lb_dummy", "wheel_rb_dummy").mapNotNull { wName ->
            frameIndexByName[wName]?.let { idx -> wName to worldOffsets[idx] }
        }
    }

    val bodyColor = Color(preview.bodyColorArgb)
    val texPixels = preview.texturePreviewPixels
    val texSize = preview.texturePreviewSize

    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        Icons.Rounded.ViewInAr,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary
                    )
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text("3D Photo-Mapped DFF Preview", style = MaterialTheme.typography.titleMedium)
                        Text(
                            preview.subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(
                    onClick = {
                        yaw = 0.72f
                        pitch = 0.28f
                    },
                    modifier = Modifier.testTag("reset_3d_view_button")
                ) {
                    Icon(Icons.Rounded.RestartAlt, contentDescription = "Reset 3D view")
                }
            }

            Spacer(Modifier.height(8.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(250.dp)
                    .background(
                        Brush.radialGradient(
                            colors = listOf(Color(0xFF1A2232), Color(0xFF0A0D13))
                        ),
                        shape = MaterialTheme.shapes.medium
                    )
                    .pointerInput(Unit) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            yaw += dragAmount.x * 0.01f
                            pitch = (pitch + dragAmount.y * 0.008f).coerceIn(-1.1f, 1.25f)
                        }
                    }
                    .testTag("car_3d_viewport")
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val cx = size.width * 0.5f
                    val cy = size.height * 0.54f
                    val scale = minOf(size.width, size.height) * 0.165f
                    val cosY = cos(yaw); val sinY = sin(yaw)
                    val cosP = cos(pitch); val sinP = sin(pitch)

                    fun project(x: Float, y: Float, z: Float): FloatArray {
                        val rx = x * cosY - y * sinY
                        val ry = x * sinY + y * cosY
                        val rz = z * cosP + ry * sinP
                        val depth = ry * cosP - z * sinP
                        val persp = 6.4f / (6.4f + depth * 0.45f).coerceAtLeast(1.5f)
                        return floatArrayOf(cx + rx * scale * persp, cy - rz * scale * persp, depth)
                    }

                    val gridColor = Color(0xFF38BDF8).copy(alpha = 0.14f)
                    for (g in -3..3) {
                        val a = project(g.toFloat(), -3f, -0.68f)
                        val b = project(g.toFloat(), 3f, -0.68f)
                        drawLine(gridColor, Offset(a[0], a[1]), Offset(b[0], b[1]), strokeWidth = 1f)
                        val c = project(-3f, g.toFloat(), -0.68f)
                        val d = project(3f, g.toFloat(), -0.68f)
                        drawLine(gridColor, Offset(c[0], c[1]), Offset(d[0], d[1]), strokeWidth = 1f)
                    }

                    val projectedTris = ArrayList<ProjectedTri>(2048)

                    for ((offset, part) in renderInstances) {
                        val ox = offset[0]; val oy = offset[1]; val oz = offset[2]
                        val verts = part.vertices
                        val norms = part.normals
                        val uvs = part.uvs
                        val tris = part.triangles
                        var t = 0
                        while (t + 3 < tris.size) {
                            val vIdx0 = tris[t]
                            val vIdx1 = tris[t + 1]
                            val vIdx2 = tris[t + 2]
                            val matId = tris[t + 3]

                            val i0 = vIdx0 * 3
                            val i1 = vIdx1 * 3
                            val i2 = vIdx2 * 3

                            val p0 = project(verts[i0] + ox, verts[i0 + 1] + oy, verts[i0 + 2] + oz)
                            val p1 = project(verts[i1] + ox, verts[i1 + 1] + oy, verts[i1 + 2] + oz)
                            val p2 = project(verts[i2] + ox, verts[i2 + 1] + oy, verts[i2 + 2] + oz)

                            val nx = norms[i0]; val ny = norms[i0 + 1]; val nz = norms[i0 + 2]
                            val light = (0.48f + max(0f, nx * 0.35f + ny * 0.42f + nz * 0.84f) * 0.52f).coerceIn(0.38f, 1.05f)

                            val base = if (texPixels != null && uvs.size > max(vIdx0, max(vIdx1, vIdx2)) * 2 + 1) {
                                val uMean = ((uvs[vIdx0 * 2] + uvs[vIdx1 * 2] + uvs[vIdx2 * 2]) / 3f).coerceIn(0f, 1f)
                                val vMean = ((uvs[vIdx0 * 2 + 1] + uvs[vIdx1 * 2 + 1] + uvs[vIdx2 * 2 + 1]) / 3f).coerceIn(0f, 1f)
                                val tx = (uMean * (texSize - 1)).roundToInt().coerceIn(0, texSize - 1)
                                val ty = (vMean * (texSize - 1)).roundToInt().coerceIn(0, texSize - 1)
                                val argb = texPixels[ty * texSize + tx]
                                Color(
                                    red = AndroidColor.red(argb) / 255f,
                                    green = AndroidColor.green(argb) / 255f,
                                    blue = AndroidColor.blue(argb) / 255f,
                                    alpha = 1f
                                )
                            } else {
                                when (matId) {
                                    1 -> Color(0xFF282C34)
                                    2 -> Color(0xFF2B3F56)
                                    else -> bodyColor
                                }
                            }

                            val shaded = Color(
                                red = (base.red * light).coerceIn(0f, 1f),
                                green = (base.green * light).coerceIn(0f, 1f),
                                blue = (base.blue * light).coerceIn(0f, 1f),
                                alpha = if (matId == 2) 0.90f else 1f
                            )

                            projectedTris.add(
                                ProjectedTri(
                                    p0[0], p0[1],
                                    p1[0], p1[1],
                                    p2[0], p2[1],
                                    depth = (p0[2] + p1[2] + p2[2]) / 3f,
                                    fillColor = shaded
                                )
                            )
                            t += 4
                        }
                    }

                    projectedTris.sortByDescending { it.depth }

                    val wireColor = Color(0xFF38BDF8).copy(alpha = 0.28f)
                    val path = Path()
                    for (tri in projectedTris) {
                        path.reset()
                        path.moveTo(tri.x0, tri.y0)
                        path.lineTo(tri.x1, tri.y1)
                        path.lineTo(tri.x2, tri.y2)
                        path.close()
                        drawPath(path, tri.fillColor)
                        if (showWireframe) {
                            drawPath(path, wireColor, style = Stroke(width = 1f))
                        }
                    }

                    if (showPivots) {
                        val pivotColor = Color(0xFFFF9E1B)
                        for ((_, wp) in wheelDummyPositions) {
                            val pt = project(wp[0], wp[1], wp[2])
                            val c = Offset(pt[0], pt[1])
                            drawCircle(pivotColor, radius = 6f, center = c, style = Stroke(width = 2f))
                            drawCircle(Color.White, radius = 2.5f, center = c)
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = showWireframe,
                    onClick = { showWireframe = !showWireframe },
                    leadingIcon = {
                        Icon(Icons.Rounded.GridOn, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                    label = { Text("Wireframe", style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.testTag("toggle_wireframe_chip")
                )
                FilterChip(
                    selected = showPivots,
                    onClick = { showPivots = !showPivots },
                    label = { Text("Wheel Pivots (4)", style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.testTag("toggle_pivots_chip")
                )
            }
        }
    }
}
