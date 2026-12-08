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

    private val renderer = ReactorRenderer()

    init {
        setEGLContextClientVersion(2)
        setEGLConfigChooser(8, 8, 8, 8, 16, 0)
        preserveEGLContextOnPause = true
        setRenderer(renderer)
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    fun setSpeaking(active: Boolean) {
        renderer.speaking = active
    }
}

private data class Vertex(
    val x: Float,
    val y: Float,
    val z: Float,
    val nx: Float,
    val ny: Float,
    val nz: Float
)

private class Mesh(
    val buffer: FloatBuffer,
    val count: Int
)

private data class Part(
    val mesh: Mesh,
    val color: FloatArray,
    val emission: Float = 0f
)

private data class Orbit(
    val parts: List<Part>,
    val radius: Float,
    val width: Float,
    val axis: Float,
    val initial: Float,
    val speed: Float,
    val spin: Float,
    val holographic: Boolean,
    val glow: Mesh
)

private fun mesh(
    geometry: MeshBuilder.() -> Unit
): Mesh {
    return MeshBuilder()
        .apply(geometry)
        .build()
}

private class MeshBuilder {

    private val data = ArrayList<Float>()

    private fun vertex(v: Vertex) {
        data.add(v.x)
        data.add(v.y)
        data.add(v.z)
        data.add(v.nx)
        data.add(v.ny)
        data.add(v.nz)
    }

    private fun quad(
        a: Vertex,
        b: Vertex,
        c: Vertex,
        d: Vertex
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
        width: Float,
        depth: Float,
        z: Float = 0f,
        start: Float = 0f,
        sweep: Float = 360f
    ) {

        val bevel =
            minOf(width, depth) * 0.40f

        val section = arrayOf(
            floatArrayOf(width - bevel, -depth),
            floatArrayOf(width, -depth + bevel),
            floatArrayOf(width, depth - bevel),
            floatArrayOf(width - bevel, depth),
            floatArrayOf(-width + bevel, depth),
            floatArrayOf(-width, depth - bevel),
            floatArrayOf(-width, -depth + bevel),
            floatArrayOf(-width + bevel, -depth)
        )

        val segments =
            (sweep / 2.5f)
                .toInt()
                .coerceAtLeast(2)

        fun point(
            angle: Float,
            offset: FloatArray,
            nr: Float,
            nz: Float
        ): Vertex {

            val rad =
                Math.toRadians(angle.toDouble())

            val c = cos(rad).toFloat()
            val s = sin(rad).toFloat()
            val r = radius + offset[0]

            return Vertex(
                r * c,
                r * s,
                z + offset[1],
                nr * c,
                nr * s,
                nz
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

            val nr = dz / length
            val nz = -dr / length

            for (i in 0 until segments) {

                val a =
                    start + sweep * i / segments

                val b =
                    start + sweep * (i + 1) / segments

                quad(
                    point(a, p, nr, nz),
                    point(b, p, nr, nz),
                    point(b, q, nr, nz),
                    point(a, q, nr, nz)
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

                val center = Vertex(
                    radius * c,
                    radius * s,
                    z,
                    nx,
                    ny,
                    0f
                )

                fun p(offset: FloatArray): Vertex {
                    return Vertex(
                        (radius + offset[0]) * c,
                        (radius + offset[0]) * s,
                        z + offset[1],
                        nx,
                        ny,
                        0f
                    )
                }

                for (i in section.indices) {
                    vertex(center)
                    vertex(p(section[i]))
                    vertex(
                        p(section[(i + 1) % section.size])
                    )
                }
            }

            cap(start, -1f)
            cap(start + sweep, 1f)
        }
    }

    fun ribbon(
        radius: Float,
        depth: Float,
        z: Float = 0f,
        start: Float = 0f,
        sweep: Float = 360f
    ) {

        val segments =
            (sweep / 2f)
                .toInt()
                .coerceAtLeast(1)

        fun point(
            angle: Float,
            offset: Float
        ): Vertex {

            val rad =
                Math.toRadians(angle.toDouble())

            val c = cos(rad).toFloat()
            val s = sin(rad).toFloat()

            return Vertex(
                radius * c,
                radius * s,
                z + offset,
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
                point(a, -depth),
                point(b, -depth),
                point(b, depth),
                point(a, depth)
            )
        }
    }

    fun annulus(
        radius: Float,
        width: Float,
        z: Float
    ) {

        fun p(
            r: Float,
            angle: Double
        ): Vertex {

            return Vertex(
                r * cos(angle).toFloat(),
                r * sin(angle).toFloat(),
                z,
                0f, 0f, 1f
            )
        }

        for (i in 0 until 180) {

            val a = Math.PI * i / 90.0
            val b = Math.PI * (i + 1) / 90.0

            quad(
                p(radius - width, a),
                p(radius + width, a),
                p(radius + width, b),
                p(radius - width, b)
            )
        }
    }

    fun sphere(
        radius: Float,
        z: Float = 0f,
        latitude: Int = 32,
        longitude: Int = 64
    ) {

        fun p(
            lat: Int,
            lon: Int
        ): Vertex {

            val theta =
                Math.PI * lat / latitude

            val phi =
                2.0 * Math.PI * lon / longitude

            val x =
                (sin(theta) * cos(phi)).toFloat()

            val y = cos(theta).toFloat()

            val nz =
                (sin(theta) * sin(phi)).toFloat()

            return Vertex(
                x * radius,
                y * radius,
                nz * radius + z,
                x, y, nz
            )
        }

        for (lat in 0 until latitude) {
            for (lon in 0 until longitude) {
                quad(
                    p(lat, lon),
                    p(lat + 1, lon),
                    p(lat + 1, lon + 1),
                    p(lat, lon + 1)
                )
            }
        }
    }

    fun halo(radius: Float) {
        quad(
            Vertex(-radius, -radius, 0f, 0f, 0f, 1f),
            Vertex(radius, -radius, 0f, 0f, 0f, 1f),
            Vertex(radius, radius, 0f, 0f, 0f, 1f),
            Vertex(-radius, radius, 0f, 0f, 0f, 1f)
        )
    }

    fun build(): Mesh {

        val buffer =
            ByteBuffer.allocateDirect(
                data.size * 4
            )
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()

        for (value in data) {
            buffer.put(value)
        }

        buffer.position(0)

        return Mesh(
            buffer,
            data.size / 6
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
    private val vm = FloatArray(16)
    private val mvp = FloatArray(16)

    private var program = 0

    private var aPosition = 0
    private var aNormal = 0

    private var uMvp = 0
    private var uModel = 0
    private var uColor = 0
    private var uCore = 0
    private var uEmission = 0
    private var uMode = 0
    private var uGlowRadius = 0
    private var uGlowWidth = 0

    private var uRoughness = 0
    private var uMetallic = 0

    private val steel =
        floatArrayOf(0.16f, 0.21f, 0.27f)

    private val dark =
        floatArrayOf(0.025f, 0.038f, 0.055f)

    private val titanium =
        floatArrayOf(0.46f, 0.53f, 0.61f)

    private val polished =
        floatArrayOf(0.70f, 0.77f, 0.84f)

    private val blue =
        floatArrayOf(0.02f, 0.68f, 1f)

    private val dimBlue =
        floatArrayOf(0.008f, 0.12f, 0.24f)

    private val hologramBlue =
        floatArrayOf(0.015f, 0.31f, 0.52f)

    private val hologramEdge =
        floatArrayOf(0.07f, 0.67f, 1f)

    private val glowBlue =
        floatArrayOf(0.008f, 0.22f, 0.42f)

    private val backgroundBlue =
        floatArrayOf(0.005f, 0.045f, 0.095f)

    private val core =
        floatArrayOf(0.025f, 0.76f, 1f)

    private lateinit var orbits: List<Orbit>
    private lateinit var coreParts: List<Part>
    private lateinit var outerFrame: List<Part>

    private lateinit var energySphere: Mesh
    private lateinit var energyHalo: Mesh
    private lateinit var backgroundHalo: Mesh
    private lateinit var outerGlow: Mesh

    private var previousTime = 0L
    private var elapsed = 0f
    private var speechBlend = 0f

    override fun onSurfaceCreated(
        gl: GL10?,
        config: EGLConfig?
    ) {

        GLES20.glClearColor(
            0.001f, 0.003f, 0.008f, 1f
        )

        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthFunc(GLES20.GL_LEQUAL)
        GLES20.glDisable(GLES20.GL_CULL_FACE)

        program = createProgram()

        aPosition =
            GLES20.glGetAttribLocation(
                program, "aPosition"
            )

        aNormal =
            GLES20.glGetAttribLocation(
                program, "aNormal"
            )

        uMvp = uniform("uMvp")
        uModel = uniform("uModel")
        uColor = uniform("uColor")
        uCore = uniform("uCore")
        uEmission = uniform("uEmission")
        uMode = uniform("uMode")
        uGlowRadius = uniform("uGlowRadius")
        uGlowWidth = uniform("uGlowWidth")

        uRoughness = uniform("uRoughness")
        uMetallic = uniform("uMetallic")

        orbits = listOf(

            mechanicalOrbit(
                2.00f, 0.112f, 0.085f,
                20, 0f, 20f, 8f, 4f
            ),

            holographicOrbit(
                1.78f, 0.135f,
                72f, 65f, -12f, -7f
            ),

            mechanicalOrbit(
                1.57f, 0.105f, 0.075f,
                18, 144f, 105f, 18f, 9f
            ),

            holographicOrbit(
                1.37f, 0.115f,
                36f, 145f, -24f, -11f
            ),

            mechanicalOrbit(
                1.17f, 0.082f, 0.060f,
                14, 108f, 35f, 30f, 14f
            )
        )

        coreParts = createCore()
        outerFrame = createOuterFrame()

        energySphere = mesh {
            sphere(0.225f, 0.105f)
        }

        energyHalo = mesh {
            halo(1.10f)
        }

        backgroundHalo = mesh {
            halo(3.0f)
        }

        outerGlow = mesh {
            annulus(2.55f, 0.20f, 0.16f)
            annulus(2.29f, 0.18f, 0.15f)
        }

        Matrix.setLookAtM(
            view, 0,
            0f, 0f, 6.4f,
            0f, 0f, 0f,
            0f, 1f, 0f
        )

        previousTime =
            SystemClock.elapsedRealtime()
    }

    private fun uniform(name: String): Int {
        return GLES20.glGetUniformLocation(
            program, name
        )
    }

    private fun createCore(): List<Part> {

        val parts = mutableListOf<Part>()

        fun add(
            color: FloatArray,
            emission: Float = 0f,
            geometry: MeshBuilder.() -> Unit
        ) {
            parts.add(
                Part(
                    mesh(geometry),
                    color,
                    emission
                )
            )
        }

        add(dark) {
            ring(0.57f, 0.34f, 0.16f, -0.08f)
            ring(0.84f, 0.06f, 0.12f, 0.02f)
            ring(0.30f, 0.08f, 0.13f, 0.02f)
        }

        add(steel) {

            ring(0.85f, 0.045f, 0.10f, 0.08f)
            ring(0.76f, 0.045f, 0.10f, 0.10f)
            ring(0.35f, 0.055f, 0.09f, 0.13f)

            for (i in 0 until 12) {
                ring(
                    0.55f, 0.18f, 0.065f,
                    0.10f,
                    i * 30f + 2f,
                    26f
                )
            }
        }

        add(core, 0.98f) {

            for (i in 0 until 12) {
                ring(
                    0.55f, 0.132f, 0.017f,
                    0.181f,
                    i * 30f + 4f,
                    22f
                )
            }

            ring(0.28f, 0.014f, 0.008f, 0.25f)
            ring(0.79f, 0.009f, 0.008f, 0.22f)
        }

        add(dark) {

            for (i in 0 until 12) {
                for (j in 0 until 10) {
                    ring(
                        0.433f + j * 0.026f,
                        0.003f,
                        0.004f,
                        0.203f,
                        i * 30f + 4f,
                        22f
                    )
                }
            }
        }

        add(titanium) {

            for (i in 0 until 6) {

                val a = i * 60f - 5f

                ring(
                    0.56f, 0.245f, 0.070f,
                    0.23f, a, 10f
                )

                ring(
                    0.79f, 0.075f, 0.060f,
                    0.25f, a - 2f, 14f
                )
            }
        }

        add(polished, 0.015f) {

            ring(0.88f, 0.018f, 0.018f, 0.19f)
            ring(0.81f, 0.012f, 0.018f, 0.23f)
            ring(0.36f, 0.013f, 0.018f, 0.24f)
            ring(0.31f, 0.010f, 0.012f, 0.27f)

            for (i in 0 until 6) {

                ring(
                    0.56f, 0.215f, 0.009f,
                    0.307f,
                    i * 60f - 3.5f,
                    7f
                )
            }
        }

        add(steel) {

            for (i in 0 until 36) {

                ring(
                    0.84f, 0.025f, 0.014f,
                    0.245f,
                    i * 10f + 1f,
                    7f
                )
            }

            ring(0.25f, 0.025f, 0.025f, 0.23f)
        }

        add(dark) {

            for (i in 0 until 24) {

                ring(
                    0.34f, 0.025f, 0.015f,
                    0.27f,
                    i * 15f + 2f,
                    11f
                )
            }
        }

        add(core, 1f) {

            for (i in 0 until 36) {

                ring(
                    0.84f, 0.014f, 0.008f,
                    0.262f,
                    i * 10f + 2f,
                    4f
                )

                ring(
                    0.34f, 0.010f, 0.006f,
                    0.288f,
                    i * 10f + 2f,
                    5f
                )
            }

            for (i in 0 until 18) {

                ring(
                    0.245f, 0.009f, 0.006f,
                    0.275f,
                    i * 20f + 1f,
                    14f
                )
            }

            ring(0.225f, 0.006f, 0.006f, 0.22f)
        }

        return parts
    }

    private fun mechanicalOrbit(
        radius: Float,
        width: Float,
        depth: Float,
        sections: Int,
        axis: Float,
        initial: Float,
        speed: Float,
        spin: Float
    ): Orbit {

        val span = 360f / sections
        val parts = mutableListOf<Part>()

        fun add(
            color: FloatArray,
            emission: Float = 0f,
            geometry: MeshBuilder.() -> Unit
        ) {
            parts.add(
                Part(
                    mesh(geometry),
                    color,
                    emission
                )
            )
        }

        add(dark) {
            ring(radius, width, depth)
        }

        add(titanium) {

            for (side in listOf(-1f, 1f)) {

                for (i in 0 until sections) {

                    ring(
                        radius,
                        width * 0.90f,
                        0.023f,
                        side * (depth + 0.005f),
                        i * span + span * 0.04f,
                        span * 0.92f
                    )
                }
            }

            ring(
                radius + width * 0.82f,
                0.012f,
                depth * 0.82f
            )

            ring(
                radius - width * 0.82f,
                0.012f,
                depth * 0.82f
            )
        }

        add(dark) {

            for (side in listOf(-1f, 1f)) {

                for (i in 0 until sections) {

                    val a = i * span

                    ring(
                        radius,
                        width * 0.55f,
                        0.007f,
                        side * (depth + 0.031f),
                        a + span * 0.15f,
                        span * 0.70f
                    )

                    for (j in 0 until 5) {

                        ring(
                            radius,
                            width * 0.68f,
                            0.005f,
                            side * (depth + 0.032f),
                            a + span *
                                (0.03f + j * 0.02f),
                            span * 0.009f
                        )
                    }
                }
            }
        }

        add(polished) {

            for (side in listOf(-1f, 1f)) {

                ring(
                    radius + width * 0.90f,
                    0.012f,
                    0.015f,
                    side * (depth + 0.012f)
                )

                ring(
                    radius - width * 0.90f,
                    0.012f,
                    0.015f,
                    side * (depth + 0.012f)
                )

                for (i in 0 until sections) {

                    ring(
                        radius,
                        width * 0.84f,
                        0.013f,
                        side * (depth + 0.026f),
                        i * span + span * 0.87f,
                        span * 0.08f
                    )
                }
            }
        }

        add(blue, 1f) {

            for (side in listOf(-1f, 1f)) {

                for (i in 0 until sections) {

                    val a = i * span

                    for (j in 0 until 3) {

                        ring(
                            radius,
                            width * 0.43f,
                            0.009f,
                            side * (depth + 0.043f),
                            a + span *
                                (0.16f + j * 0.21f),
                            span * 0.18f
                        )
                    }

                    ring(
                        radius + width * 0.68f,
                        0.004f,
                        0.004f,
                        side * (depth + 0.036f),
                        a + span * 0.15f,
                        span * 0.70f
                    )

                    ring(
                        radius - width * 0.68f,
                        0.004f,
                        0.004f,
                        side * (depth + 0.036f),
                        a + span * 0.15f,
                        span * 0.70f
                    )
                }
            }
        }

        val glowWidth = width + 0.095f

        val glow = mesh {

            annulus(
                radius,
                glowWidth,
                depth + 0.055f
            )

            annulus(
                radius,
                glowWidth,
                -depth - 0.055f
            )
        }

        return Orbit(
            parts,
            radius,
            glowWidth,
            axis,
            initial,
            speed,
            spin,
            false,
            glow
        )
    }

    private fun holographicOrbit(
        radius: Float,
        width: Float,
        axis: Float,
        initial: Float,
        speed: Float,
        spin: Float
    ): Orbit {

        val surface = Part(
            mesh {
                ribbon(radius, width)
            },
            dimBlue,
            1f
        )

        val grid = Part(
            mesh {

                for (i in 0 until 120) {

                    ribbon(
                        radius + 0.001f,
                        width,
                        0f,
                        i * 3f,
                        0.26f
                    )
                }

                for (j in -4..4) {

                    ribbon(
                        radius + 0.003f,
                        0.002f,
                        j * width / 4f
                    )
                }

                for (i in 0 until 36) {

                    ribbon(
                        radius + 0.004f,
                        width * 0.16f,
                        width * 0.65f,
                        i * 10f,
                        2.5f
                    )

                    ribbon(
                        radius + 0.004f,
                        width * 0.16f,
                        -width * 0.65f,
                        i * 10f,
                        2.5f
                    )
                }
            },
            hologramBlue,
            1f
        )

        val edge = Part(
            mesh {

                ribbon(
                    radius + 0.005f,
                    0.005f,
                    width
                )

                ribbon(
                    radius + 0.005f,
                    0.005f,
                    -width
                )

                for (i in 0 until 24) {

                    ribbon(
                        radius + 0.006f,
                        0.009f,
                        0f,
                        i * 15f + 2f,
                        5f
                    )
                }
            },
            hologramEdge,
            1f
        )

        val glowWidth = 0.13f

        val glow = mesh {
            annulus(radius, glowWidth, width)
            annulus(radius, glowWidth, -width)
        }

        return Orbit(
            listOf(surface, grid, edge),
            radius,
            glowWidth,
            axis,
            initial,
            speed,
            spin,
            true,
            glow
        )
    }

    private fun createOuterFrame(): List<Part> {

        val parts = mutableListOf<Part>()

        parts.add(
            Part(
                mesh {

                    ring(2.55f, 0.13f, 0.085f)
                    ring(2.29f, 0.045f, 0.05f)
                    ring(2.83f, 0.035f, 0.03f)
                },
                dark
            )
        )

        parts.add(
            Part(
                mesh {

                    for (i in 0 until 18) {

                        ring(
                            2.55f, 0.105f, 0.025f,
                            0.09f,
                            i * 20f + 1f,
                            13f
                        )
                    }

                    ring(
                        2.68f, 0.012f, 0.012f,
                        0.10f
                    )

                    ring(
                        2.42f, 0.012f, 0.012f,
                        0.10f
                    )
                },
                titanium
            )
        )

        parts.add(
            Part(
                mesh {

                    for (i in 0 until 18) {

                        ring(
                            2.55f, 0.065f, 0.012f,
                            0.126f,
                            i * 20f + 14f,
                            4f
                        )

                        ring(
                            2.29f, 0.017f, 0.009f,
                            0.066f,
                            i * 20f + 2f,
                            7f
                        )

                        ring(
                            2.83f, 0.008f, 0.008f,
                            0.04f,
                            i * 20f,
                            11f
                        )
                    }

                    for (i in 0 until 180) {

                        ring(
                            2.39f, 0.013f, 0.004f,
                            0.09f,
                            i * 2f,
                            0.35f
                        )
                    }
                },
                blue,
                0.98f
            )
        )

        return parts
    }

    override fun onSurfaceChanged(
        gl: GL10?,
        width: Int,
        height: Int
    ) {

        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)

        GLES20.glViewport(0, 0, w, h)

        val aspect =
            w.toFloat() / h.toFloat()

        val halfY =
            0.35f * maxOf(1f, 1f / aspect)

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

        elapsed = (elapsed + delta) % 3600f

        updateCore(delta)

        GLES20.glClear(
            GLES20.GL_COLOR_BUFFER_BIT or
                GLES20.GL_DEPTH_BUFFER_BIT
        )

        GLES20.glUseProgram(program)

        GLES20.glUniform3f(
            uCore,
            core[0],
            core[1],
            core[2]
        )

        beginAdditive()

        Matrix.setIdentityM(model, 0)

        Matrix.translateM(
            model, 0,
            0f, 0f, -1.5f
        )

        draw(
            backgroundHalo,
            backgroundBlue,
            1f,
            5f
        )

        endAdditive()

        orientFrame()

        for (part in outerFrame) {
            drawPart(part)
        }

        for (orbit in orbits) {

            if (orbit.holographic) continue

            orientOrbit(orbit)

            for (part in orbit.parts) {
                drawPart(part)
            }
        }

        orientCore()

        for (part in coreParts) {
            drawPart(part)
        }

        draw(
            energySphere,
            core,
            1f,
            2f
        )

        beginAdditive()

        for (orbit in orbits) {

            orientOrbit(orbit)

            if (orbit.holographic) {

                for (part in orbit.parts) {

                    draw(
                        part.mesh,
                        part.color,
                        part.emission,
                        3f
                    )
                }
            }

            GLES20.glUniform1f(
                uGlowRadius,
                orbit.radius
            )

            GLES20.glUniform1f(
                uGlowWidth,
                orbit.width
            )

            draw(
                orbit.glow,
                glowBlue,
                1f,
                4f
            )
        }

        orientFrame()

        GLES20.glUniform1f(
            uGlowRadius, 2.55f
        )

        GLES20.glUniform1f(
            uGlowWidth, 0.20f
        )

        draw(
            outerGlow,
            glowBlue,
            1f,
            4f
        )

        GLES20.glUniform1f(
            uGlowRadius, 2.29f
        )

        GLES20.glUniform1f(
            uGlowWidth, 0.18f
        )

        draw(
            outerGlow,
            glowBlue,
            1f,
            4f
        )

        orientCore()

        Matrix.translateM(
            model, 0,
            0f, 0f, 0.38f
        )

        draw(
            energyHalo,
            core,
            1f,
            1f
        )

        endAdditive()
    }

    private fun orientCore() {

        Matrix.setIdentityM(model, 0)

        Matrix.scaleM(
            model, 0,
            1.14f, 1.14f, 1.14f
        )
    }

    private fun orientFrame() {

        Matrix.setIdentityM(model, 0)

        Matrix.translateM(
            model, 0,
            0f, 0f, -0.82f
        )

        Matrix.rotateM(
            model, 0,
            elapsed * 2f,
            0f, 0f, 1f
        )
    }

    private fun orientOrbit(orbit: Orbit) {

        Matrix.setIdentityM(model, 0)

        val rad =
            Math.toRadians(
                orbit.axis.toDouble()
            )

        Matrix.rotateM(
            model, 0,
            (orbit.initial +
                elapsed * orbit.speed) % 360f,
            cos(rad).toFloat(),
            sin(rad).toFloat(),
            0f
        )

        Matrix.rotateM(
            model, 0,
            (elapsed * orbit.spin) % 360f,
            0f, 0f, 1f
        )
    }

    private fun updateCore(delta: Float) {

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

        core[0] =
            0.025f + 0.975f * speechBlend

        core[1] =
            0.76f - 0.72f * speechBlend

        core[2] =
            1f - 0.98f * speechBlend
    }

    private fun beginAdditive() {

        GLES20.glEnable(GLES20.GL_BLEND)

        GLES20.glBlendFunc(
            GLES20.GL_ONE,
            GLES20.GL_ONE
        )

        GLES20.glDepthMask(false)
    }

    private fun endAdditive() {

        GLES20.glDepthMask(true)

        GLES20.glDisable(GLES20.GL_BLEND)
    }

    private fun drawPart(part: Part) {

        val roughness = when {

            part.color === polished -> 0.22f

            part.color === titanium -> 0.34f

            part.color === steel -> 0.43f

            part.color === dark -> 0.65f

            else -> 0.40f
        }

        val metallic = when {

            part.color === polished -> 1f

            part.color === titanium -> 0.95f

            part.color === steel -> 0.85f

            part.color === dark -> 0.55f

            else -> 0f
        }

        draw(
            part.mesh,
            part.color,
            part.emission,
            0f,
            roughness,
            metallic
        )
    }

    private fun draw(
        mesh: Mesh,
        color: FloatArray,
        emission: Float,
        mode: Float = 0f,
        roughness: Float = 0.4f,
        metallic: Float = 0f
    ) {

        Matrix.multiplyMM(
            vm, 0,
            view, 0,
            model, 0
        )

        Matrix.multiplyMM(
            mvp, 0,
            projection, 0,
            vm, 0
        )

        GLES20.glUniformMatrix4fv(
            uMvp, 1, false, mvp, 0
        )

        GLES20.glUniformMatrix4fv(
            uModel, 1, false, model, 0
        )

        GLES20.glUniform3f(
            uColor,
            color[0],
            color[1],
            color[2]
        )

        GLES20.glUniform1f(
            uEmission, emission
        )

        GLES20.glUniform1f(
            uMode, mode
        )

        GLES20.glUniform1f(
            uRoughness, roughness
        )

        GLES20.glUniform1f(
            uMetallic, metallic
        )

        val buffer = mesh.buffer

        buffer.position(0)

        GLES20.glVertexAttribPointer(
            aPosition,
            3,
            GLES20.GL_FLOAT,
            false,
            24,
            buffer
        )

        GLES20.glEnableVertexAttribArray(
            aPosition
        )

        buffer.position(3)

        GLES20.glVertexAttribPointer(
            aNormal,
            3,
            GLES20.GL_FLOAT,
            false,
            24,
            buffer
        )

        GLES20.glEnableVertexAttribArray(
            aNormal
        )

        GLES20.glDrawArrays(
            GLES20.GL_TRIANGLES,
            0,
            mesh.count
        )

        GLES20.glDisableVertexAttribArray(
            aPosition
        )

        GLES20.glDisableVertexAttribArray(
            aNormal
        )
    }

    private fun compile(
        type: Int,
        source: String
    ): Int {

        val shader =
            GLES20.glCreateShader(type)

        GLES20.glShaderSource(
            shader, source
        )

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

        val vs = compile(
            GLES20.GL_VERTEX_SHADER,
            VERTEX_SHADER
        )

        val fs = compile(
            GLES20.GL_FRAGMENT_SHADER,
            FRAGMENT_SHADER
        )

        val p = GLES20.glCreateProgram()

        GLES20.glAttachShader(p, vs)
        GLES20.glAttachShader(p, fs)
        GLES20.glLinkProgram(p)

        val status = IntArray(1)

        GLES20.glGetProgramiv(
            p,
            GLES20.GL_LINK_STATUS,
            status,
            0
        )

        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)

        if (status[0] == 0) {

            val error =
                GLES20.glGetProgramInfoLog(p)

            GLES20.glDeleteProgram(p)

            throw IllegalStateException(
                "OpenGL link error: $error"
            )
        }

        return p
    }

    companion object {

        private const val VERTEX_SHADER = """
            attribute vec3 aPosition;
            attribute vec3 aNormal;

            uniform mat4 uMvp;
            uniform mat4 uModel;

            varying mediump vec3 vNormal;
            varying mediump vec3 vWorld;
            varying mediump vec3 vLocal;
            varying mediump vec3 vTangent;

            void main() {

                vWorld =
                    (uModel *
                    vec4(aPosition, 1.0)).xyz;

                vLocal = aPosition;

                vNormal =
                    normalize(
                        (uModel *
                        vec4(aNormal, 0.0)).xyz
                    );

                vec3 tangent =
                    vec3(
                        -aPosition.y,
                        aPosition.x,
                        0.0
                    );

                vTangent =
                    (uModel *
                    vec4(tangent, 0.0)).xyz;

                gl_Position =
                    uMvp * vec4(aPosition, 1.0);
            }
        """

        private const val FRAGMENT_SHADER = """
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif

            uniform vec3 uColor;
            uniform vec3 uCore;

            uniform float uEmission;
            uniform float uMode;
            uniform float uGlowRadius;
            uniform float uGlowWidth;
            uniform float uRoughness;
            uniform float uMetallic;

            varying mediump vec3 vNormal;
            varying mediump vec3 vWorld;
            varying mediump vec3 vLocal;
            varying mediump vec3 vTangent;

            const float PI = 3.14159265;

            // Filmowe mapowanie tonalne.

            vec3 toneMap(vec3 x) {

                x = max(x, vec3(0.0));

                vec3 mapped =
                    (x * (2.51 * x + 0.03)) /
                    (x * (2.43 * x + 0.59) + 0.14);

                return pow(
                    clamp(mapped, 0.0, 1.0),
                    vec3(0.4545)
                );
            }

            // Fresnel Schlick.

            vec3 fresnelSchlick(
                float cosine,
                vec3 f0
            ) {

                return f0 +
                    (1.0 - f0) *
                    pow(
                        1.0 -
                        clamp(cosine, 0.0, 1.0),
                        5.0
                    );
            }

            // Rozklad mikropowierzchni GGX.

            float distributionGGX(
                vec3 n,
                vec3 h,
                float roughness
            ) {

                float a =
                    roughness * roughness;

                float a2 = a * a;

                float nh =
                    max(dot(n, h), 0.0);

                float denominator =
                    nh * nh *
                    (a2 - 1.0) + 1.0;

                return a2 /
                    max(
                        PI *
                        denominator *
                        denominator,
                        0.0001
                    );
            }

            // Maskowanie mikropowierzchni.

            float geometrySchlick(
                float nv,
                float roughness
            ) {

                float r =
                    roughness + 1.0;

                float k =
                    r * r / 8.0;

                return nv /
                    max(
                        nv * (1.0 - k) + k,
                        0.0001
                    );
            }

            float geometrySmith(
                vec3 n,
                vec3 v,
                vec3 l,
                float roughness
            ) {

                float nv =
                    max(dot(n, v), 0.0);

                float nl =
                    max(dot(n, l), 0.0);

                return
                    geometrySchlick(nv, roughness) *
                    geometrySchlick(nl, roughness);
            }

            // Model odbicia Cook-Torrance.

            vec3 directLight(
                vec3 n,
                vec3 v,
                vec3 l,
                vec3 radiance,
                vec3 base,
                vec3 f0,
                float roughness,
                float metallic
            ) {

                vec3 sum = v + l;

                vec3 h =
                    sum / max(length(sum), 0.001);

                float nv =
                    max(dot(n, v), 0.0);

                float nl =
                    max(dot(n, l), 0.0);

                float d =
                    distributionGGX(
                        n, h, roughness
                    );

                float g =
                    geometrySmith(
                        n, v, l, roughness
                    );

                vec3 f =
                    fresnelSchlick(
                        max(dot(h, v), 0.0),
                        f0
                    );

                vec3 specular =
                    (d * g * f) /
                    max(
                        4.0 * nv * nl,
                        0.001
                    );

                vec3 kd =
                    (1.0 - f) *
                    (1.0 - metallic);

                vec3 diffuse =
                    kd * base / PI;

                return
                    (diffuse + specular) *
                    radiance * nl;
            }

            // Proceduralne oswietlenie otoczenia.

            vec3 environmentLight(
                vec3 reflection,
                float roughness
            ) {

                float sharpness =
                    mix(
                        65.0,
                        5.0,
                        roughness
                    );

                float stripA =
                    pow(
                        max(
                            1.0 -
                            abs(reflection.y - 0.32),
                            0.0
                        ),
                        sharpness
                    );

                float stripB =
                    pow(
                        max(
                            1.0 -
                            abs(reflection.x + 0.48),
                            0.0
                        ),
                        sharpness * 0.65
                    );

                float panel =
                    pow(
                        max(
                            dot(
                                reflection,
                                normalize(
                                    vec3(
                                        0.4,
                                        0.7,
                                        0.8
                                    )
                                )
                            ),
                            0.0
                        ),
                        sharpness * 0.3
                    );

                vec3 environment =
                    vec3(0.008, 0.013, 0.022);

                environment +=
                    vec3(1.5, 1.65, 1.9) *
                    stripA;

                environment +=
                    vec3(0.12, 0.45, 0.9) *
                    stripB;

                environment +=
                    vec3(0.9, 0.95, 1.0) *
                    panel;

                return environment;
            }

            void main() {

                // Atmosfera tla.

                if (uMode > 4.5) {

                    float r =
                        length(vLocal.xy);

                    float haze =
                        exp(-r * r * 0.45);

                    float offset =
                        (r - 2.35) * 2.5;

                    float ringHaze =
                        exp(-offset * offset) *
                        0.65;

                    gl_FragColor =
                        vec4(
                            uColor *
                            (haze + ringHaze),
                            1.0
                        );

                    return;
                }

                // Poswiata orbitalna.

                if (uMode > 3.5) {

                    float r =
                        length(vLocal.xy);

                    float d =
                        abs(r - uGlowRadius) /
                        max(uGlowWidth, 0.001);

                    float glow =
                        exp(-d * d * 5.0) *
                        (1.0 - smoothstep(
                            0.55, 1.0, d
                        ));

                    gl_FragColor =
                        vec4(
                            uColor * glow * 0.55,
                            1.0
                        );

                    return;
                }

                // Poswiata centralna.

                if (uMode > 0.5 &&
                    uMode < 1.5) {

                    vec2 p =
                        vLocal.xy / 1.10;

                    float r = length(p);

                    float wide =
                        exp(-r * r * 10.0) *
                        0.30;

                    float narrow =
                        exp(-r * r * 65.0) *
                        0.85;

                    float horizontal =
                        exp(-abs(p.y) * 110.0) *
                        exp(-abs(p.x) * 5.5);

                    float vertical =
                        exp(-abs(p.x) * 110.0) *
                        exp(-abs(p.y) * 5.5);

                    float fade =
                        1.0 - smoothstep(
                            0.70, 1.0, r
                        );

                    gl_FragColor =
                        vec4(
                            uColor *
                            (
                                wide +
                                narrow +
                                (horizontal +
                                 vertical) * 0.5
                            ) * fade,
                            1.0
                        );

                    return;
                }

                vec3 n =
                    normalize(vNormal);

                vec3 v =
                    normalize(
                        vec3(0.0, 0.0, 6.4) -
                        vWorld
                    );

                float facing =
                    clamp(
                        dot(n, v),
                        0.0,
                        1.0
                    );

                // Holograficzny material.

                if (uMode > 2.5) {

                    float fresnel =
                        pow(
                            1.0 -
                            clamp(
                                abs(dot(n, v)),
                                0.0,
                                1.0
                            ),
                            2.0
                        );

                    gl_FragColor =
                        vec4(
                            uColor *
                            (0.70 + fresnel * 1.25),
                            1.0
                        );

                    return;
                }

                // Jadro energetyczne.

                if (uMode > 1.5) {

                    float a =
                        atan(
                            vLocal.y,
                            vLocal.x + 0.00001
                        );

                    float rays =
                        pow(
                            0.5 +
                            0.5 * cos(a * 12.0),
                            8.0
                        );

                    float rim =
                        pow(
                            1.0 - facing,
                            2.0
                        );

                    float white =
                        pow(facing, 11.0);

                    vec3 energy =
                        uColor *
                        (
                            0.60 +
                            facing * 0.70 +
                            rim * 0.35 +
                            rays * 0.25
                        );

                    energy +=
                        vec3(0.95) * white;

                    gl_FragColor =
                        vec4(
                            clamp(
                                energy,
                                0.0,
                                1.0
                            ),
                            1.0
                        );

                    return;
                }

                // Material emisyjny.

                if (uEmission > 0.90) {

                    vec3 energy =
                        uColor * 1.2;

                    float shine =
                        pow(facing, 8.0);

                    energy +=
                        vec3(0.14) * shine;

                    gl_FragColor =
                        vec4(
                            clamp(
                                energy,
                                0.0,
                                1.0
                            ),
                            1.0
                        );

                    return;
                }

                // Mikrofaktura szczotkowanej stali.

                float radial =
                    length(vLocal.xy);

                float angle =
                    atan(
                        vLocal.y,
                        vLocal.x + 0.00001
                    );

                float scratches =
                    sin(
                        radial * 310.0 +
                        sin(angle * 17.0) * 0.4 +
                        vLocal.z * 36.0
                    );

                float micro =
                    sin(
                        radial * 142.0 +
                        vLocal.z * 84.0
                    );

                float brush =
                    scratches * 0.65 +
                    micro * 0.35;

                vec3 tangent =
                    vTangent -
                    n * dot(vTangent, n);

                tangent /=
                    max(length(tangent), 0.001);

                n =
                    normalize(
                        n +
                        tangent *
                        brush *
                        0.025 *
                        uMetallic
                    );

                float roughness =
                    clamp(
                        uRoughness +
                        brush * 0.025,
                        0.20,
                        0.95
                    );

                vec3 base =
                    max(
                        uColor *
                        (0.97 + brush * 0.03),
                        vec3(0.001)
                    );

                vec3 f0 =
                    mix(
                        vec3(0.04),
                        base,
                        uMetallic
                    );

                vec3 key =
                    normalize(
                        vec3(3.0, 5.0, 7.0)
                    );

                vec3 fill =
                    normalize(
                        vec3(-5.0, -2.0, 3.0)
                    );

                vec3 rimLight =
                    normalize(
                        vec3(0.5, -4.0, 1.0)
                    );

                vec3 result =
                    directLight(
                        n, v, key,
                        vec3(3.8, 4.1, 4.5),
                        base,
                        f0,
                        roughness,
                        uMetallic
                    );

                result +=
                    directLight(
                        n, v, fill,
                        vec3(0.4, 1.2, 2.5),
                        base,
                        f0,
                        roughness,
                        uMetallic
                    );

                result +=
                    directLight(
                        n, v, rimLight,
                        vec3(0.3, 0.8, 1.6),
                        base,
                        f0,
                        roughness,
                        uMetallic
                    );

                // Symulowane odbicie otoczenia.

                vec3 reflected =
                    reflect(-v, n);

                vec3 env =
                    environmentLight(
                        reflected,
                        roughness
                    );

                float nv =
                    max(dot(n, v), 0.0);

                vec3 fresnel =
                    fresnelSchlick(
                        nv, f0
                    );

                result +=
                    env *
                    fresnel *
                    (0.95 - roughness * 0.45);

                result +=
                    base *
                    vec3(0.015, 0.025, 0.04);

                // Oswietlenie metalowych powierzchni
                // przez centralny reaktor.

                vec3 toCore =
                    vec3(0.0, 0.0, 0.12) -
                    vWorld;

                float distanceSquared =
                    dot(toCore, toCore);

                vec3 coreDirection =
                    toCore /
                    max(
                        sqrt(distanceSquared),
                        0.001
                    );

                float attenuation =
                    1.0 /
                    (1.0 + distanceSquared * 4.0);

                float coreDiffuse =
                    max(
                        dot(n, coreDirection),
                        0.0
                    );

                result +=
                    uCore *
                    attenuation *
                    (0.025 + coreDiffuse * 0.35) *
                    (0.2 + base);

                vec3 color =
                    toneMap(result);

                gl_FragColor =
                    vec4(color, 1.0);
            }
        """
    }
    }
