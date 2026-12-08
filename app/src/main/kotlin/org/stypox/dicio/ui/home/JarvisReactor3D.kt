package org.stypox.dicio.ui.home

import android.content.Context
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.SystemClock
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class JarvisReactor3D(context: Context) :
    GLSurfaceView(context) {

    private val reactorRenderer = ReactorRenderer()

    init {
        setEGLContextClientVersion(2)
        setEGLConfigChooser(8, 8, 8, 8, 16, 0)
        preserveEGLContextOnPause = true
        setRenderer(reactorRenderer)
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    fun setSpeaking(active: Boolean) {
        reactorRenderer.speaking = active
    }
}

private data class Vertex3D(
    val x: Float,
    val y: Float,
    val z: Float,
    val nx: Float,
    val ny: Float,
    val nz: Float
)

private class ReactorMesh(
    val buffer: FloatBuffer,
    val vertexCount: Int
)

private data class RingAssembly(
    val metal: ReactorMesh,
    val plates: ReactorMesh,
    val recesses: ReactorMesh,
    val lights: ReactorMesh,
    val edges: ReactorMesh
)

private data class HologramAssembly(
    val surface: ReactorMesh,
    val grid: ReactorMesh,
    val edges: ReactorMesh
)

private data class CorePart(
    val mesh: ReactorMesh,
    val color: FloatArray,
    val emission: Float
)

private data class Orbit(
    val assembly: RingAssembly?,
    val hologram: HologramAssembly?,
    val axisAngle: Float,
    val initialAngle: Float,
    val orbitSpeed: Float,
    val spinSpeed: Float
)

private class MeshBuilder {

    private val values = ArrayList<Float>()

    private fun vertex(v: Vertex3D) {
        values.add(v.x)
        values.add(v.y)
        values.add(v.z)
        values.add(v.nx)
        values.add(v.ny)
        values.add(v.nz)
    }

    private fun quad(
        a: Vertex3D,
        b: Vertex3D,
        c: Vertex3D,
        d: Vertex3D
    ) {
        vertex(a)
        vertex(b)
        vertex(c)
        vertex(a)
        vertex(c)
        vertex(d)
    }

    fun ring(
        radius: Float,
        halfWidth: Float,
        halfDepth: Float,
        centerZ: Float = 0f,
        start: Float = 0f,
        sweep: Float = 360f
    ) {

        val w = halfWidth
        val d = halfDepth
        val b = minOf(w, d) * 0.35f

        val section = arrayOf(
            floatArrayOf(w - b, -d),
            floatArrayOf(w, -d + b),
            floatArrayOf(w, d - b),
            floatArrayOf(w - b, d),
            floatArrayOf(-w + b, d),
            floatArrayOf(-w, d - b),
            floatArrayOf(-w, -d + b),
            floatArrayOf(-w + b, -d)
        )

        val segments =
            (sweep / 2.5f)
                .toInt()
                .coerceAtLeast(2)

        fun point(
            angle: Float,
            offset: FloatArray,
            normalR: Float,
            normalZ: Float
        ): Vertex3D {

            val rad =
                Math.toRadians(angle.toDouble())

            val c = cos(rad).toFloat()
            val s = sin(rad).toFloat()
            val r = radius + offset[0]

            return Vertex3D(
                r * c,
                r * s,
                centerZ + offset[1],
                normalR * c,
                normalR * s,
                normalZ
            )
        }

        for (face in section.indices) {

            val p = section[face]
            val q =
                section[(face + 1) % section.size]

            val dr = q[0] - p[0]
            val dz = q[1] - p[1]

            val length =
                sqrt(dr * dr + dz * dz)
                    .coerceAtLeast(0.00001f)

            val normalR = dz / length
            val normalZ = -dr / length

            for (i in 0 until segments) {

                val a =
                    start + sweep * i / segments

                val next =
                    start + sweep * (i + 1) / segments

                quad(
                    point(a, p, normalR, normalZ),
                    point(next, p, normalR, normalZ),
                    point(next, q, normalR, normalZ),
                    point(a, q, normalR, normalZ)
                )
            }
        }

        if (sweep < 359.9f) {

            fun cap(
                angle: Float,
                direction: Float
            ) {

                val rad =
                    Math.toRadians(angle.toDouble())

                val c = cos(rad).toFloat()
                val s = sin(rad).toFloat()

                val nx = -s * direction
                val ny = c * direction

                val center = Vertex3D(
                    radius * c,
                    radius * s,
                    centerZ,
                    nx,
                    ny,
                    0f
                )

                fun capPoint(
                    offset: FloatArray
                ): Vertex3D {

                    val r = radius + offset[0]

                    return Vertex3D(
                        r * c,
                        r * s,
                        centerZ + offset[1],
                        nx,
                        ny,
                        0f
                    )
                }

                for (i in section.indices) {
                    vertex(center)
                    vertex(capPoint(section[i]))
                    vertex(
                        capPoint(
                            section[(i + 1) % section.size]
                        )
                    )
                }
            }

            cap(start, -1f)
            cap(start + sweep, 1f)
        }
    }

    fun ribbon(
        radius: Float,
        halfDepth: Float,
        centerZ: Float = 0f,
        start: Float = 0f,
        sweep: Float = 360f
    ) {

        val segments =
            (sweep / 2f)
                .toInt()
                .coerceAtLeast(1)

        fun point(
            angle: Float,
            z: Float
        ): Vertex3D {

            val rad =
                Math.toRadians(angle.toDouble())

            val c = cos(rad).toFloat()
            val s = sin(rad).toFloat()

            return Vertex3D(
                radius * c,
                radius * s,
                centerZ + z,
                c,
                s,
                0f
            )
        }

        for (i in 0 until segments) {

            val a =
                start + sweep * i / segments

            val b =
                start + sweep * (i + 1) / segments

            quad(
                point(a, -halfDepth),
                point(b, -halfDepth),
                point(b, halfDepth),
                point(a, halfDepth)
            )
        }
    }

    fun sphere(
        radius: Float,
        centerZ: Float = 0f,
        latitude: Int = 32,
        longitude: Int = 64
    ) {

        fun point(
            lat: Int,
            lon: Int
        ): Vertex3D {

            val theta =
                Math.PI * lat / latitude

            val phi =
                2.0 * Math.PI * lon / longitude

            val x =
                (sin(theta) * cos(phi)).toFloat()

            val y =
                cos(theta).toFloat()

            val z =
                (sin(theta) * sin(phi)).toFloat()

            return Vertex3D(
                x * radius,
                y * radius,
                z * radius + centerZ,
                x,
                y,
                z
            )
        }

        for (lat in 0 until latitude) {
            for (lon in 0 until longitude) {

                quad(
                    point(lat, lon),
                    point(lat + 1, lon),
                    point(lat + 1, lon + 1),
                    point(lat, lon + 1)
                )
            }
        }
    }

    fun halo(radius: Float) {

        quad(
            Vertex3D(
                -radius, -radius, 0f,
                0f, 0f, 1f
            ),
            Vertex3D(
                radius, -radius, 0f,
                0f, 0f, 1f
            ),
            Vertex3D(
                radius, radius, 0f,
                0f, 0f, 1f
            ),
            Vertex3D(
                -radius, radius, 0f,
                0f, 0f, 1f
            )
        )
    }

    fun build(): ReactorMesh {

        val buffer =
            ByteBuffer.allocateDirect(
                values.size * 4
            )
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()

        for (value in values) {
            buffer.put(value)
        }

        buffer.position(0)

        return ReactorMesh(
            buffer,
            values.size / 6
        )
    }
}

private class ReactorRenderer :
    GLSurfaceView.Renderer {

    @Volatile
    var speaking = false

    private val projection = FloatArray(16)
    private val view = FloatArray(16)
    private val model = FloatArray(16)
    private val viewModel = FloatArray(16)
    private val mvp = FloatArray(16)

    private var program = 0

    private var positionAttribute = 0
    private var normalAttribute = 0

    private var mvpUniform = 0
    private var modelUniform = 0
    private var colorUniform = 0
    private var emissionUniform = 0
    private var haloUniform = 0
    private var coreColorUniform = 0

    private lateinit var orbits: List<Orbit>
    private lateinit var coreParts: List<CorePart>
    private lateinit var energySphere: ReactorMesh
    private lateinit var energyHalo: ReactorMesh

    private var previousTime = 0L
    private var animationTime = 0f
    private var speechBlend = 0f

    private val steel =
        floatArrayOf(0.19f, 0.25f, 0.32f)

    private val titanium =
        floatArrayOf(0.48f, 0.56f, 0.64f)

    private val darkSteel =
        floatArrayOf(0.035f, 0.055f, 0.085f)

    private val polishedMetal =
        floatArrayOf(0.72f, 0.80f, 0.88f)

    private val blue =
        floatArrayOf(0.035f, 0.72f, 1f)

    private val hologramSurface =
        floatArrayOf(0.008f, 0.095f, 0.16f)

    private val hologramGrid =
        floatArrayOf(0.025f, 0.32f, 0.48f)

    private val hologramEdge =
        floatArrayOf(0.14f, 0.76f, 1f)

    private val coreColor =
        FloatArray(3)

    override fun onSurfaceCreated(
        gl: GL10?,
        config: EGLConfig?
    ) {

        GLES20.glClearColor(
            0.002f, 0.005f, 0.012f, 1f
        )

        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthFunc(GLES20.GL_LEQUAL)
        GLES20.glDisable(GLES20.GL_CULL_FACE)

        program = createProgram()

        positionAttribute =
            GLES20.glGetAttribLocation(
                program, "aPosition"
            )

        normalAttribute =
            GLES20.glGetAttribLocation(
                program, "aNormal"
            )

        mvpUniform =
            GLES20.glGetUniformLocation(
                program, "uMvp"
            )

        modelUniform =
            GLES20.glGetUniformLocation(
                program, "uModel"
            )

        colorUniform =
            GLES20.glGetUniformLocation(
                program, "uColor"
            )

        emissionUniform =
            GLES20.glGetUniformLocation(
                program, "uEmission"
            )

        haloUniform =
            GLES20.glGetUniformLocation(
                program, "uHalo"
            )

        coreColorUniform =
            GLES20.glGetUniformLocation(
                program, "uCoreColor"
            )

        orbits = listOf(

            Orbit(
                createRing(
                    1.90f, 0.075f, 0.050f, 24
                ),
                null,
                0f, 20f, 8f, 4f
            ),

            Orbit(
                null,
                createHologram(
                    1.68f, 0.10f
                ),
                72f, 65f, -12f, -7f
            ),

            Orbit(
                createRing(
                    1.46f, 0.070f, 0.050f, 18
                ),
                null,
                144f, 105f, 18f, 9f
            ),

            Orbit(
                null,
                createHologram(
                    1.24f, 0.085f
                ),
                36f, 145f, -24f, -11f
            ),

            Orbit(
                createRing(
                    1.03f, 0.060f, 0.040f, 14
                ),
                null,
                108f, 35f, 30f, 14f
            )
        )

        coreParts = createMechanicalCore()

        energySphere =
            MeshBuilder().apply {
                sphere(0.23f, 0.10f)
            }.build()

        energyHalo =
            MeshBuilder().apply {
                halo(1.10f)
            }.build()

        Matrix.setLookAtM(
            view, 0,
            0f, 0f, 6.4f,
            0f, 0f, 0f,
            0f, 1f, 0f
        )

        previousTime =
            SystemClock.elapsedRealtime()
    }

    private fun createMechanicalCore():
        List<CorePart> {

        val parts = mutableListOf<CorePart>()

        fun add(
            color: FloatArray,
            emission: Float = 0f,
            geometry: MeshBuilder.() -> Unit
        ) {

            parts.add(
                CorePart(
                    MeshBuilder()
                        .apply(geometry)
                        .build(),
                    color,
                    emission
                )
            )
        }

        add(darkSteel) {
            ring(0.55f, 0.32f, 0.10f, -0.07f)
            ring(0.82f, 0.07f, 0.09f, 0.02f)
        }

        add(steel) {

            ring(0.83f, 0.045f, 0.075f, 0.11f)
            ring(0.73f, 0.045f, 0.060f, 0.10f)
            ring(0.34f, 0.055f, 0.060f, 0.14f)

            for (i in 0 until 12) {
                ring(
                    0.55f,
                    0.175f,
                    0.055f,
                    0.095f,
                    i * 30f + 2f,
                    26f
                )
            }
        }

        add(coreColor, 0.94f) {

            for (i in 0 until 12) {
                ring(
                    0.55f,
                    0.128f,
                    0.018f,
                    0.17f,
                    i * 30f + 4f,
                    22f
                )
            }

            ring(0.285f, 0.012f, 0.010f, 0.23f)
            ring(0.77f, 0.008f, 0.008f, 0.19f)
        }

        add(darkSteel) {

            for (i in 0 until 12) {
                for (j in 0 until 5) {

                    ring(
                        0.445f + j * 0.051f,
                        0.006f,
                        0.006f,
                        0.193f,
                        i * 30f + 4f,
                        22f
                    )
                }
            }
        }

        add(titanium) {

            for (i in 0 until 6) {

                val angle = i * 60f - 4f

                ring(
                    0.56f, 0.235f, 0.055f,
                    0.21f, angle, 8f
                )

                ring(
                    0.77f, 0.065f, 0.045f,
                    0.245f, angle - 2f, 12f
                )
            }
        }

        add(polishedMetal, 0.04f) {

            ring(0.865f, 0.009f, 0.012f, 0.16f)
            ring(0.81f, 0.011f, 0.010f, 0.19f)
            ring(0.365f, 0.012f, 0.012f, 0.21f)
            ring(0.31f, 0.010f, 0.012f, 0.245f)

            for (i in 0 until 6) {

                ring(
                    0.57f,
                    0.185f,
                    0.009f,
                    0.272f,
                    i * 60f - 1.5f,
                    3f
                )
            }
        }

        add(darkSteel) {

            for (i in 0 until 24) {

                ring(
                    0.835f,
                    0.019f,
                    0.008f,
                    0.195f,
                    i * 15f + 6f,
                    3f
                )
            }

            ring(0.255f, 0.022f, 0.026f, 0.19f)
        }

        add(coreColor, 0.98f) {

            for (i in 0 until 24) {

                ring(
                    0.335f,
                    0.012f,
                    0.007f,
                    0.23f,
                    i * 15f + 2f,
                    8f
                )

                ring(
                    0.835f,
                    0.018f,
                    0.009f,
                    0.205f,
                    i * 15f + 1f,
                    4f
                )
            }

            ring(0.245f, 0.009f, 0.012f, 0.23f)
        }

        return parts
    }

    private fun createHologram(
        radius: Float,
        width: Float
    ): HologramAssembly {

        val surface =
            MeshBuilder().apply {

                ribbon(radius, width)

                ring(
                    radius, 0.026f, 0.003f, width
                )

                ring(
                    radius, 0.026f, 0.003f, -width
                )

            }.build()

        val grid =
            MeshBuilder().apply {

                for (i in 0 until 120) {

                    ribbon(
                        radius + 0.001f,
                        width,
                        0f,
                        i * 3f,
                        0.22f
                    )
                }

                for (j in -3..3) {

                    ribbon(
                        radius + 0.002f,
                        0.0018f,
                        j * width / 3f
                    )
                }

                for (i in 0 until 36) {

                    ribbon(
                        radius + 0.003f,
                        width * 0.16f,
                        width * 0.68f,
                        i * 10f + 1f,
                        2.5f
                    )

                    ribbon(
                        radius + 0.003f,
                        width * 0.16f,
                        -width * 0.68f,
                        i * 10f + 1f,
                        2.5f
                    )
                }

            }.build()

        val edges =
            MeshBuilder().apply {

                ribbon(
                    radius + 0.004f,
                    0.004f,
                    width
                )

                ribbon(
                    radius + 0.004f,
                    0.004f,
                    -width
                )

                ring(
                    radius + 0.022f,
                    0.003f,
                    0.003f,
                    width
                )

                ring(
                    radius - 0.022f,
                    0.003f,
                    0.003f,
                    -width
                )

                for (i in 0 until 18) {

                    ribbon(
                        radius + 0.005f,
                        0.007f,
                        0f,
                        i * 20f + 3f,
                        6f
                    )
                }

            }.build()

        return HologramAssembly(
            surface, grid, edges
        )
    }

    override fun onSurfaceChanged(
        gl: GL10?,
        width: Int,
        height: Int
    ) {

        val safeWidth = width.coerceAtLeast(1)
        val safeHeight = height.coerceAtLeast(1)

        GLES20.glViewport(
            0, 0, safeWidth, safeHeight
        )

        val aspect =
            safeWidth.toFloat() /
                safeHeight.toFloat()

        val halfY =
            0.36f * maxOf(1f, 1f / aspect)

        val halfX = halfY * aspect

        Matrix.frustumM(
            projection, 0,
            -halfX, halfX,
            -halfY, halfY,
            1f, 30f
        )
    }

    override fun onDrawFrame(gl: GL10?) {

        val now =
            SystemClock.elapsedRealtime()

        val delta =
            ((now - previousTime) / 1000f)
                .coerceIn(0f, 0.05f)

        previousTime = now

        animationTime =
            (animationTime + delta) % 3600f

        updateCoreColor(delta)

        GLES20.glClear(
            GLES20.GL_COLOR_BUFFER_BIT or
                GLES20.GL_DEPTH_BUFFER_BIT
        )

        GLES20.glUseProgram(program)

        GLES20.glUniform3f(
            coreColorUniform,
            coreColor[0],
            coreColor[1],
            coreColor[2]
        )

        GLES20.glUniform1f(
            haloUniform, 0f
        )

        for (orbit in orbits) {

            val assembly =
                orbit.assembly ?: continue

            orientOrbit(
                orbit, animationTime
            )

            drawRing(assembly, blue)
        }

        Matrix.setIdentityM(model, 0)

        for (part in coreParts) {

            draw(
                part.mesh,
                part.color,
                part.emission
            )
        }

        GLES20.glUniform1f(
            haloUniform, 2f
        )

        draw(
            energySphere,
            coreColor,
            1f
        )

        GLES20.glUniform1f(
            haloUniform, 0f
        )

        drawCoreHalo()

        GLES20.glEnable(GLES20.GL_BLEND)

        GLES20.glBlendFunc(
            GLES20.GL_ONE,
            GLES20.GL_ONE
        )

        GLES20.glDepthMask(false)

        GLES20.glUniform1f(
            haloUniform, 3f
        )

        for (orbit in orbits) {

            val hologram =
                orbit.hologram ?: continue

            orientOrbit(
                orbit, animationTime
            )

            draw(
                hologram.surface,
                hologramSurface,
                1f
            )

            draw(
                hologram.grid,
                hologramGrid,
                1f
            )

            draw(
                hologram.edges,
                hologramEdge,
                1f
            )
        }

        GLES20.glUniform1f(
            haloUniform, 0f
        )

        GLES20.glDepthMask(true)

        GLES20.glDisable(GLES20.GL_BLEND)
    }

    private fun updateCoreColor(
        delta: Float
    ) {

        val target =
            if (speaking) 1f else 0f

        val step = delta * 4f

        speechBlend = when {

            speechBlend < target ->
                minOf(
                    target,
                    speechBlend + step
                )

            speechBlend > target ->
                maxOf(
                    target,
                    speechBlend - step
                )

            else -> speechBlend
        }

        coreColor[0] =
            0.04f + 0.96f * speechBlend

        coreColor[1] =
            0.76f - 0.71f * speechBlend

        coreColor[2] =
            1f - 0.97f * speechBlend
    }

    private fun orientOrbit(
        orbit: Orbit,
        seconds: Float
    ) {

        Matrix.setIdentityM(model, 0)

        val radians =
            Math.toRadians(
                orbit.axisAngle.toDouble()
            )

        val axisX = cos(radians).toFloat()
        val axisY = sin(radians).toFloat()

        val angle =
            (
                orbit.initialAngle +
                    seconds * orbit.orbitSpeed
            ) % 360f

        Matrix.rotateM(
            model, 0,
            angle,
            axisX, axisY, 0f
        )

        Matrix.rotateM(
            model, 0,
            (seconds * orbit.spinSpeed) % 360f,
            0f, 0f, 1f
        )
    }

    private fun drawCoreHalo() {

        GLES20.glEnable(GLES20.GL_BLEND)

        GLES20.glBlendFunc(
            GLES20.GL_ONE,
            GLES20.GL_ONE
        )

        GLES20.glDepthMask(false)

        Matrix.setIdentityM(model, 0)

        Matrix.translateM(
            model, 0,
            0f, 0f, 0.36f
        )

        GLES20.glUniform1f(
            haloUniform, 1f
        )

        draw(
            energyHalo, coreColor, 1f
        )

        GLES20.glUniform1f(
            haloUniform, 0f
        )

        GLES20.glDepthMask(true)

        GLES20.glDisable(GLES20.GL_BLEND)
    }

    private fun createRing(
        radius: Float,
        width: Float,
        depth: Float,
        sections: Int
    ): RingAssembly {

        val span = 360f / sections

        val metal =
            MeshBuilder().apply {

                ring(
                    radius,
                    width * 0.94f,
                    depth * 0.90f
                )

            }.build()

        val plates =
            MeshBuilder().apply {

                for (side in listOf(-1f, 1f)) {
                    for (i in 0 until sections) {

                        val angle = i * span

                        ring(
                            radius,
                            width * 0.82f,
                            0.010f,
                            side * (depth + 0.004f),
                            angle + span * 0.045f,
                            span * 0.91f
                        )

                        ring(
                            radius,
                            width * 0.74f,
                            0.012f,
                            side * (depth + 0.012f),
                            angle + span * 0.88f,
                            span * 0.09f
                        )
                    }
                }

            }.build()

        val recesses =
            MeshBuilder().apply {

                for (side in listOf(-1f, 1f)) {

                    for (i in 0 until sections) {

                        val angle = i * span

                        ring(
                            radius,
                            width * 0.51f,
                            0.008f,
                            side * (depth + 0.016f),
                            angle + span * 0.13f,
                            span * 0.69f
                        )

                        for (j in 0 until 3) {

                            ring(
                                radius,
                                width * 0.65f,
                                0.006f,
                                side * (depth + 0.019f),
                                angle +
                                    span *
                                    (0.03f + j * 0.027f),
                                span * 0.013f
                            )
                        }
                    }

                    ring(
                        radius + width * 0.63f,
                        width * 0.045f,
                        0.006f,
                        side * (depth + 0.015f)
                    )

                    ring(
                        radius - width * 0.63f,
                        width * 0.045f,
                        0.006f,
                        side * (depth + 0.015f)
                    )
                }

            }.build()

        val lights =
            MeshBuilder().apply {

                for (side in listOf(-1f, 1f)) {
                    for (i in 0 until sections) {

                        val angle = i * span

                        for (j in 0 until 3) {

                            ring(
                                radius,
                                width * 0.40f,
                                0.006f,
                                side * (depth + 0.025f),
                                angle +
                                    span *
                                    (0.16f + j * 0.21f),
                                span * 0.18f
                            )
                        }

                        ring(
                            radius + width * 0.70f,
                            width * 0.035f,
                            0.004f,
                            side * (depth + 0.018f),
                            angle + span * 0.20f,
                            span * 0.56f
                        )

                        ring(
                            radius - width * 0.70f,
                            width * 0.035f,
                            0.004f,
                            side * (depth + 0.018f),
                            angle + span * 0.20f,
                            span * 0.56f
                        )
                    }
                }

            }.build()

        val edges =
            MeshBuilder().apply {

                for (side in listOf(-1f, 1f)) {

                    ring(
                        radius + width * 0.86f,
                        width * 0.085f,
                        0.012f,
                        side * (depth + 0.008f)
                    )

                    ring(
                        radius - width * 0.86f,
                        width * 0.085f,
                        0.012f,
                        side * (depth + 0.008f)
                    )

                    for (i in 0 until sections) {

                        ring(
                            radius,
                            width * 0.72f,
                            0.008f,
                            side * (depth + 0.024f),
                            i * span + span * 0.89f,
                            span * 0.045f
                        )
                    }
                }

                ring(
                    radius + width * 0.94f,
                    0.007f,
                    depth * 0.22f
                )

                ring(
                    radius - width * 0.94f,
                    0.007f,
                    depth * 0.22f
                )

            }.build()

        return RingAssembly(
            metal,
            plates,
            recesses,
            lights,
            edges
        )
    }

    private fun drawRing(
        ring: RingAssembly,
        lightColor: FloatArray
    ) {

        draw(ring.metal, darkSteel, 0f)
        draw(ring.plates, titanium, 0f)
        draw(ring.recesses, darkSteel, 0f)
        draw(ring.edges, polishedMetal, 0.04f)
        draw(ring.lights, lightColor, 0.98f)
    }

    private fun draw(
        mesh: ReactorMesh,
        color: FloatArray,
        emission: Float
    ) {

        Matrix.multiplyMM(
            viewModel, 0,
            view, 0,
            model, 0
        )

        Matrix.multiplyMM(
            mvp, 0,
            projection, 0,
            viewModel, 0
        )

        GLES20.glUniformMatrix4fv(
            mvpUniform, 1, false, mvp, 0
        )

        GLES20.glUniformMatrix4fv(
            modelUniform, 1, false, model, 0
        )

        GLES20.glUniform3f(
            colorUniform,
            color[0],
            color[1],
            color[2]
        )

        GLES20.glUniform1f(
            emissionUniform, emission
        )

        val buffer = mesh.buffer

        buffer.position(0)

        GLES20.glVertexAttribPointer(
            positionAttribute,
            3,
            GLES20.GL_FLOAT,
            false,
            24,
            buffer
        )

        GLES20.glEnableVertexAttribArray(
            positionAttribute
        )

        buffer.position(3)

        GLES20.glVertexAttribPointer(
            normalAttribute,
            3,
            GLES20.GL_FLOAT,
            false,
            24,
            buffer
        )

        GLES20.glEnableVertexAttribArray(
            normalAttribute
        )

        GLES20.glDrawArrays(
            GLES20.GL_TRIANGLES,
            0,
            mesh.vertexCount
        )

        GLES20.glDisableVertexAttribArray(
            positionAttribute
        )

        GLES20.glDisableVertexAttribArray(
            normalAttribute
        )
    }

    private fun compileShader(
        type: Int,
        source: String
    ): Int {

        val shader = GLES20.glCreateShader(type)

        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)

        val status = IntArray(1)

        GLES20.glGetShaderiv(
            shader,
            GLES20.GL_COMPILE_STATUS,
            status,
            0
        )

        if (status[0] == 0) {

            val error =
                GLES20.glGetShaderInfoLog(shader)

            GLES20.glDeleteShader(shader)

            throw IllegalStateException(
                "Shader error: $error"
            )
        }

        return shader
    }

    private fun createProgram(): Int {

        val vertex = compileShader(
            GLES20.GL_VERTEX_SHADER,
            VERTEX_SHADER
        )

        val fragment = compileShader(
            GLES20.GL_FRAGMENT_SHADER,
            FRAGMENT_SHADER
        )

        val result =
            GLES20.glCreateProgram()

        GLES20.glAttachShader(result, vertex)
        GLES20.glAttachShader(result, fragment)
        GLES20.glLinkProgram(result)

        val status = IntArray(1)

        GLES20.glGetProgramiv(
            result,
            GLES20.GL_LINK_STATUS,
            status,
            0
        )

        GLES20.glDeleteShader(vertex)
        GLES20.glDeleteShader(fragment)

        if (status[0] == 0) {

            val error =
                GLES20.glGetProgramInfoLog(result)

            GLES20.glDeleteProgram(result)

            throw IllegalStateException(
                "OpenGL link error: $error"
            )
        }

        return result
    }

    companion object {

        private const val VERTEX_SHADER = """
            attribute vec3 aPosition;
            attribute vec3 aNormal;

            uniform mat4 uMvp;
            uniform mat4 uModel;

            varying mediump vec3 vNormal;
            varying mediump vec3 vPosition;
            varying mediump vec3 vLocal;

            void main() {

                vec4 worldPosition =
                    uModel * vec4(aPosition, 1.0);

                vPosition = worldPosition.xyz;
                vLocal = aPosition;

                vNormal = normalize(
                    (uModel *
                    vec4(aNormal, 0.0)).xyz
                );

                gl_Position =
                    uMvp * vec4(aPosition, 1.0);
            }
        """

        private const val FRAGMENT_SHADER = """
            precision mediump float;

            uniform vec3 uColor;
            uniform vec3 uCoreColor;
            uniform float uEmission;
            uniform float uHalo;

            varying mediump vec3 vNormal;
            varying mediump vec3 vPosition;
            varying mediump vec3 vLocal;

            void main() {

                // Statyczna poswiata rdzenia.

                if (uHalo > 0.5 && uHalo < 1.5) {

                    vec2 p = vLocal.xy / 1.10;

                    float r = length(p);

                    float fade =
                        1.0 - smoothstep(
                            0.65, 1.0, r
                        );

                    float broadGlow =
                        exp(-r * r * 9.0) * 0.28;

                    float innerGlow =
                        exp(-r * r * 42.0) * 0.85;

                    float horizontal =
                        exp(-abs(p.y) * 115.0) *
                        exp(-abs(p.x) * 5.5);

                    float vertical =
                        exp(-abs(p.x) * 115.0) *
                        exp(-abs(p.y) * 5.5);

                    float flare =
                        (horizontal + vertical) * 0.38;

                    vec3 glow =
                        uColor *
                        (broadGlow + innerGlow + flare);

                    gl_FragColor =
                        vec4(glow * fade, 1.0);

                    return;
                }

                vec3 normal =
                    normalize(vNormal);

                vec3 viewer =
                    normalize(
                        vec3(0.0, 0.0, 6.4) -
                        vPosition
                    );

                // Material holograficzny.

                if (uHalo > 2.5) {

                    float facing =
                        clamp(
                            abs(dot(normal, viewer)),
                            0.0,
                            1.0
                        );

                    float fresnel =
                        pow(
                            1.0 - facing,
                            2.0
                        );

                    float contrast =
                        0.55 + fresnel * 1.25;

                    vec3 hologram =
                        uColor * contrast;

                    gl_FragColor =
                        vec4(hologram, 1.0);

                    return;
                }

                // Centralne zrodlo energii.

                if (uHalo > 1.5) {

                    float center =
                        max(
                            dot(normal, viewer),
                            0.0
                        );

                    float whiteCore =
                        pow(center, 12.0);

                    float energyRim =
                        pow(
                            1.0 - center,
                            2.5
                        );

                    vec3 energy =
                        uColor *
                        (
                            0.78 +
                            center * 0.65 +
                            energyRim * 0.35
                        );

                    energy +=
                        vec3(0.95) *
                        whiteCore;

                    gl_FragColor =
                        vec4(
                            clamp(energy, 0.0, 1.0),
                            1.0
                        );

                    return;
                }

                // Oswietlenie kierunkowe.

                vec3 light =
                    normalize(
                        vec3(3.0, 5.0, 7.0)
                    );

                vec3 secondaryLight =
                    normalize(
                        vec3(-5.0, -2.0, 3.0)
                    );

                vec3 halfway =
                    normalize(light + viewer);

                vec3 secondaryHalf =
                    normalize(
                        secondaryLight + viewer
                    );

                float diffuse =
                    max(
                        dot(normal, light),
                        0.0
                    );

                float secondary =
                    max(
                        dot(normal, secondaryLight),
                        0.0
                    );

                float specular =
                    pow(
                        max(
                            dot(normal, halfway),
                            0.0
                        ),
                        48.0
                    );

                float secondarySpecular =
                    pow(
                        max(
                            dot(normal, secondaryHalf),
                            0.0
                        ),
                        26.0
                    );

                float rim =
                    pow(
                        1.0 -
                        max(
                            dot(normal, viewer),
                            0.0
                        ),
                        3.0
                    );

                // Symulowane refleksy metaliczne.

                vec3 reflected =
                    reflect(-viewer, normal);

                float reflectionBand =
                    pow(
                        max(
                            1.0 -
                            abs(reflected.y - 0.28),
                            0.0
                        ),
                        14.0
                    );

                float reflectionStripe =
                    pow(
                        max(
                            1.0 -
                            abs(reflected.x + 0.35),
                            0.0
                        ),
                        24.0
                    );

                float metalReflectivity =
                    clamp(
                        length(uColor) * 0.75,
                        0.10,
                        1.0
                    );

                // Swiatlo emitowane przez jadro.

                vec3 coreVector =
                    vec3(0.0, 0.0, 0.10) -
                    vPosition;

                float distanceSquared =
                    dot(coreVector, coreVector);

                vec3 coreDirection =
                    coreVector /
                    max(
                        sqrt(distanceSquared),
                        0.001
                    );

                float coreDiffuse =
                    max(
                        dot(normal, coreDirection),
                        0.0
                    );

                float attenuation =
                    1.0 /
                    (1.0 + distanceSquared * 3.5);

                vec3 reflectedCore =
                    uCoreColor *
                    attenuation *
                    (0.10 + coreDiffuse * 0.80);

                vec3 metal =
                    uColor *
                    (
                        0.15 +
                        diffuse * 0.85 +
                        secondary * 0.32
                    );

                metal +=
                    vec3(0.95, 0.98, 1.0) *
                    specular * 1.20 *
                    metalReflectivity;

                metal +=
                    vec3(0.30, 0.58, 0.85) *
                    secondarySpecular * 0.45;

                metal +=
                    vec3(0.72, 0.82, 0.94) *
                    reflectionBand * 0.42 *
                    metalReflectivity;

                metal +=
                    vec3(0.30, 0.50, 0.70) *
                    reflectionStripe * 0.24 *
                    metalReflectivity;

                metal +=
                    vec3(0.035, 0.11, 0.20) *
                    rim;

                metal += reflectedCore;

                // Intensywne segmenty energetyczne.

                vec3 energy =
                    uColor *
                    (
                        1.08 +
                        diffuse * 0.25
                    );

                energy +=
                    vec3(0.16, 0.18, 0.20) *
                    diffuse;

                vec3 finalColor =
                    mix(
                        metal,
                        energy,
                        uEmission
                    );

                gl_FragColor =
                    vec4(
                        clamp(
                            finalColor,
                            0.0,
                            1.0
                        ),
                        1.0
                    );
            }
        """
    }
    }
