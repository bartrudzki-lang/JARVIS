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
    return MeshBuilder().apply(geometry).build()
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
        val bevel = minOf(width, depth) * 0.40f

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
            (sweep / 2.5f).toInt().coerceAtLeast(2)

        fun point(
            angle: Float,
            offset: FloatArray,
            nr: Float,
            nz: Float
        ): Vertex {
            val rad = Math.toRadians(angle.toDouble())
            val c = cos(rad).toFloat()
            val s = sin(rad).toFloat()
            val r = radius + offset[0]

            return Vertex(
                r * c, r * s,
                z + offset[1],
                nr * c, nr * s, nz
            )
        }

        for (face in section.indices) {
            val p = section[face]
            val q = section[(face + 1) % section.size]

            val dr = q[0] - p[0]
            val dz = q[1] - p[1]

            val length =
                sqrt(dr * dr + dz * dz)
                    .coerceAtLeast(0.00001f)

            val nr = dz / length
            val nz = -dr / length

            for (i in 0 until segments) {
                val a = start + sweep * i / segments
                val b = start + sweep * (i + 1) / segments

                quad(
                    point(a, p, nr, nz),
                    point(b, p, nr, nz),
                    point(b, q, nr, nz),
                    point(a, q, nr, nz)
                )
            }
        }

        if (sweep < 359.9f) {

            fun cap(angle: Float, direction: Float) {

                val rad = Math.toRadians(angle.toDouble())
                val c = cos(rad).toFloat()
                val s = sin(rad).toFloat()

                val nx = -s * direction
                val ny = c * direction

                val center = Vertex(
                    radius * c, radius * s,
                    z, nx, ny, 0f
                )

                fun p(offset: FloatArray): Vertex {
                    return Vertex(
                        (radius + offset[0]) * c,
                        (radius + offset[0]) * s,
                        z + offset[1],
                        nx, ny, 0f
                    )
                }

                for (i in section.indices) {
                    vertex(center)
                    vertex(p(section[i]))
                    vertex(p(section[(i + 1) % section.size]))
                }
            }

            cap(start, -1f)
            cap(start + sweep, 1f)
        }
    }

    fun solid(
        points: Array<FloatArray>,
        angle: Float,
        back: Float,
        front: Float,
        bevel: Float = 0.012f,
        slope: Float = 0f
    ) {
        val rad = Math.toRadians(angle.toDouble())
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()

        val cx =
            points.map { it[0] }.average().toFloat()

        val cy =
            points.map { it[1] }.average().toFloat()

        val upper = Array(points.size) { i ->
            floatArrayOf(
                cx + (points[i][0] - cx) * 0.91f,
                cy + (points[i][1] - cy) * 0.91f
            )
        }

        val middle =
            front - minOf(bevel, (front - back) * 0.45f)

        fun p(
            point: FloatArray,
            z: Float,
            nx: Float,
            ny: Float,
            nz: Float
        ): Vertex {
            // Shear the local solid along its radial axis and transform
            // normals by the inverse transpose of that shear.
            val slopedNx = nx - slope * nz
            val normalLength = sqrt(
                slopedNx * slopedNx + ny * ny + nz * nz
            ).coerceAtLeast(0.00001f)
            return Vertex(
                point[0] * c - point[1] * s,
                point[0] * s + point[1] * c,
                z + slope * (point[0] - cx),
                (slopedNx * c - ny * s) / normalLength,
                (slopedNx * s + ny * c) / normalLength,
                nz / normalLength
            )
        }

        for (i in 1 until points.size - 1) {
            vertex(p(upper[0], front, 0f, 0f, 1f))
            vertex(p(upper[i], front, 0f, 0f, 1f))
            vertex(p(upper[i + 1], front, 0f, 0f, 1f))

            vertex(p(points[0], back, 0f, 0f, -1f))
            vertex(p(points[i + 1], back, 0f, 0f, -1f))
            vertex(p(points[i], back, 0f, 0f, -1f))
        }

        for (i in points.indices) {

            val j = (i + 1) % points.size
            val a = points[i]
            val b = points[j]

            val dx = b[0] - a[0]
            val dy = b[1] - a[1]

            val length =
                sqrt(dx * dx + dy * dy)
                    .coerceAtLeast(0.00001f)

            val nx = dy / length
            val ny = -dx / length

            quad(
                p(a, back, nx, ny, 0f),
                p(b, back, nx, ny, 0f),
                p(b, middle, nx, ny, 0f),
                p(a, middle, nx, ny, 0f)
            )

            quad(
                p(a, middle, nx * 0.7071f, ny * 0.7071f, 0.7071f),
                p(b, middle, nx * 0.7071f, ny * 0.7071f, 0.7071f),
                p(upper[j], front, nx * 0.7071f, ny * 0.7071f, 0.7071f),
                p(upper[i], front, nx * 0.7071f, ny * 0.7071f, 0.7071f)
            )
        }
    }

    fun brace(
        angle: Float,
        inner: Float,
        outer: Float,
        innerWidth: Float,
        outerWidth: Float,
        back: Float,
        front: Float
    ) {
        solid(
            arrayOf(
                floatArrayOf(inner, -innerWidth),
                floatArrayOf(outer - 0.045f, -outerWidth),
                floatArrayOf(outer, -outerWidth * 0.60f),
                floatArrayOf(outer, outerWidth * 0.60f),
                floatArrayOf(outer - 0.045f, outerWidth),
                floatArrayOf(inner, innerWidth)
            ),
            angle,
            back,
            front
        )
    }

    fun bolt(
        distance: Float,
        angle: Float,
        radius: Float,
        back: Float,
        front: Float,
        sides: Int = 6
    ) {
        val polygon = Array(sides) { i ->

            val a = 2.0 * Math.PI * i / sides

            floatArrayOf(
                distance + radius * cos(a).toFloat(),
                radius * sin(a).toFloat()
            )
        }

        solid(
            polygon,
            angle,
            back,
            front,
            0.004f
        )
    }

    fun ribbon(
        radius: Float,
        depth: Float,
        z: Float = 0f,
        start: Float = 0f,
        sweep: Float = 360f
    ) {
        val segments =
            (sweep / 2f).toInt().coerceAtLeast(1)

        fun point(angle: Float, offset: Float): Vertex {

            val rad = Math.toRadians(angle.toDouble())
            val c = cos(rad).toFloat()
            val s = sin(rad).toFloat()

            return Vertex(
                radius * c, radius * s,
                z + offset, c, s, 0f
            )
        }

        for (i in 0 until segments) {

            val a = start + sweep * i / segments
            val b = start + sweep * (i + 1) / segments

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
        fun p(r: Float, angle: Double): Vertex {
            return Vertex(
                r * cos(angle).toFloat(),
                r * sin(angle).toFloat(),
                z, 0f, 0f, 1f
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

    // Lightweight planar arcs for the diagnostic background.
    fun hudArc(
        radius: Float,
        halfWidth: Float,
        start: Float,
        sweep: Float
    ) {
        val segments = kotlin.math.ceil(sweep / 2f)
            .toInt().coerceAtLeast(1)

        fun point(r: Float, degrees: Float): Vertex {
            val a = Math.toRadians(degrees.toDouble())
            return Vertex(
                r * cos(a).toFloat(),
                r * sin(a).toFloat(),
                0f, 0f, 0f, 1f
            )
        }

        for (i in 0 until segments) {
            val a = start + sweep * i / segments
            val b = start + sweep * (i + 1) / segments
            quad(
                point(radius - halfWidth, a),
                point(radius + halfWidth, a),
                point(radius + halfWidth, b),
                point(radius - halfWidth, b)
            )
        }
    }

    fun sphere(
        radius: Float,
        z: Float = 0f,
        latitude: Int = 32,
        longitude: Int = 64
    ) {
        fun p(lat: Int, lon: Int): Vertex {

            val theta = Math.PI * lat / latitude
            val phi = 2.0 * Math.PI * lon / longitude

            val x = (sin(theta) * cos(phi)).toFloat()
            val y = cos(theta).toFloat()
            val nz = (sin(theta) * sin(phi)).toFloat()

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
            ByteBuffer.allocateDirect(data.size * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()

        for (value in data) {
            buffer.put(value)
        }

        buffer.position(0)

        return Mesh(buffer, data.size / 6)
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
    private var bloom = JarvisBloom()

    private var aPosition = 0
    private var aNormal = 0

    private var uMvp = 0
    private var uModel = 0
    private var uColor = 0
    private var uCore = 0
    private var uEmission = 0
    private var uMode = 0
    private var uCoreDome = 0
    private var uGlowRadius = 0
    private var uGlowWidth = 0
    private var uRoughness = 0
    private var uMetallic = 0

    private val steel =
        floatArrayOf(0.095f, 0.135f, 0.185f)

    private val dark =
        floatArrayOf(0.016f, 0.025f, 0.038f)

    private val titanium =
        floatArrayOf(0.29f, 0.35f, 0.42f)

    private val polished =
        floatArrayOf(0.66f, 0.73f, 0.81f)

    private val blue =
        floatArrayOf(0.02f, 0.68f, 1f)

    private val hologramBlue =
        floatArrayOf(0.015f, 0.31f, 0.52f)

    private val hologramFace =
        floatArrayOf(0.012f, 0.22f, 0.40f)

    private val hologramEdge =
        floatArrayOf(0.045f, 0.58f, 0.90f)

    private val glowBlue =
        floatArrayOf(0.008f, 0.22f, 0.42f)

    // Only the nearest moving mechanical orbit follows the core color.
    private val innerOrbitGlow =
        floatArrayOf(0.008f, 0.22f, 0.42f)

    private val backgroundBlue =
        floatArrayOf(0.005f, 0.045f, 0.095f)

    private val frameBlue =
        floatArrayOf(0.015f, 0.44f, 0.80f)

    private val frameDim =
        floatArrayOf(0.008f, 0.16f, 0.32f)

    private val core =
        floatArrayOf(0.025f, 0.76f, 1f)

    private lateinit var orbits: List<Orbit>
    private lateinit var coreParts: List<Part>
    private lateinit var outerFrame: List<Part>

    private lateinit var energySphere: Mesh
    private lateinit var energyHalo: Mesh
    private lateinit var innerCollarGlow: Mesh
    private lateinit var opticalGlare: Mesh
    private lateinit var backgroundHalo: Mesh
    private lateinit var backgroundHud: List<Part>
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

        bloom = JarvisBloom()
        program = createProgram()

        aPosition =
            GLES20.glGetAttribLocation(program, "aPosition")

        aNormal =
            GLES20.glGetAttribLocation(program, "aNormal")

        uMvp = uniform("uMvp")
        uModel = uniform("uModel")
        uColor = uniform("uColor")
        uCore = uniform("uCore")
        uEmission = uniform("uEmission")
        uMode = uniform("uMode")
        uCoreDome = uniform("uCoreDome")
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
            sphere(0.225f, 0.105f, 40, 80)
        }

        energyHalo = mesh {
            halo(1.10f)
        }

        innerCollarGlow = mesh {
            annulus(0.302f, 0.105f, 0f)
        }

        opticalGlare = mesh {
            halo(2.65f)
        }

        backgroundHalo = mesh {
            halo(3.0f)
        }

        backgroundHud = createBackgroundHud()

        outerGlow = mesh {
            annulus(2.33f, 0.16f, 0.18f)
        }

        Matrix.setLookAtM(
            view, 0,
            0f, 0f, 5.4f,
            0f, 0f, 0f,
            0f, 1f, 0f
        )

        previousTime = SystemClock.elapsedRealtime()
    }

    private fun uniform(name: String): Int {
        return GLES20.glGetUniformLocation(program, name)
    }

    private fun createCore(): List<Part> {
        val parts = JarvisCoreGeometry.create().map { batch ->
            val color = when (batch.material) {
                JarvisCoreGeometry.Material.DARK -> dark
                JarvisCoreGeometry.Material.STEEL -> steel
                JarvisCoreGeometry.Material.TITANIUM -> titanium
                JarvisCoreGeometry.Material.POLISHED -> polished
                JarvisCoreGeometry.Material.ENERGY -> core
            }
            val emission = when (batch.material) {
                JarvisCoreGeometry.Material.ENERGY -> 1f
                JarvisCoreGeometry.Material.POLISHED -> 0.015f
                else -> 0f
            }
            val geometry = mesh {
                for (primitive in batch.primitives) {
                    when (primitive) {
                        is JarvisCoreGeometry.Primitive.Ring -> ring(
                            primitive.radius, primitive.width, primitive.depth,
                            primitive.z, primitive.start, primitive.sweep
                        )
                        is JarvisCoreGeometry.Primitive.Brace -> brace(
                            primitive.angle, primitive.inner, primitive.outer,
                            primitive.innerWidth, primitive.outerWidth,
                            primitive.back, primitive.front
                        )
                        is JarvisCoreGeometry.Primitive.Bolt -> bolt(
                            primitive.distance, primitive.angle, primitive.radius,
                            primitive.back, primitive.front, primitive.sides
                        )
                    }
                }
            }
            Part(geometry, color, emission)
        }.toMutableList()

        fun addDetail(
            color: FloatArray,
            emission: Float = 0f,
            geometry: MeshBuilder.() -> Unit
        ) {
            parts.add(Part(mesh(geometry), color, emission))
        }

        // Six alternating secondary clamps, between the original six
        // load-bearing arms. Keep the existing twelve chamber faces open.
        addDetail(dark) {
            for (i in 0 until 6) {
                val a = i * 60f
                brace(a, 0.331f, 0.789f, 0.020f, 0.037f,
                    0.055f, 0.180f)
            }
            // Fixed upper and lower sockets, not welded to rotating orbits.
            for (a in listOf(90f, 270f)) {
                brace(a, 0.750f, 0.933f, 0.072f, 0.071f,
                    0.040f, 0.255f)
            }
        }
        addDetail(steel) {
            for (i in 0 until 6) {
                val a = i * 60f
                brace(a, 0.333f, 0.778f, 0.016f, 0.032f,
                    0.165f, 0.227f)
                brace(a, 0.705f, 0.806f, 0.027f, 0.037f,
                    0.170f, 0.246f)
            }
            for (a in listOf(90f, 270f)) {
                brace(a, 0.733f, 0.932f, 0.063f, 0.065f,
                    0.235f, 0.338f)
            }
        }
        addDetail(titanium) {
            for (i in 0 until 6) {
                val a = i * 60f
                brace(a, 0.344f, 0.755f, 0.011f, 0.023f,
                    0.219f, 0.263f)
                // Continuous tapered face: narrow at the nucleus and broad
                // at the housing. The inclined face catches directional light.
                val main = 90f + a
                solid(
                    arrayOf(
                        floatArrayOf(0.350f, -0.024f),
                        floatArrayOf(0.735f, -0.062f),
                        floatArrayOf(0.795f, -0.067f),
                        floatArrayOf(0.817f, -0.044f),
                        floatArrayOf(0.817f, 0.044f),
                        floatArrayOf(0.795f, 0.067f),
                        floatArrayOf(0.735f, 0.062f),
                        floatArrayOf(0.350f, 0.024f)
                    ),
                    main, 0.285f, 0.389f, 0.017f, 0.16f
                )
            }
            for (a in listOf(90f, 270f)) {
                brace(a, 0.740f, 0.926f, 0.048f, 0.058f,
                    0.330f, 0.376f)
            }
        }
        addDetail(dark) {
            for (i in 0 until 6) {
                val a = i * 60f
                bolt(0.367f, a, 0.014f, 0.262f, 0.275f, 12)
                bolt(0.738f, a, 0.016f, 0.262f, 0.275f, 12)
                val main = 90f + a
                bolt(0.388f, main, 0.018f, 0.330f, 0.355f, 12)
                bolt(0.773f, main, 0.025f, 0.389f, 0.414f, 12)
            }
            for (a in listOf(90f, 270f)) {
                for (j in 0 until 4) {
                    ring(0.850f + j * 0.014f, 0.004f, 0.004f,
                        0.378f, a - 2.7f, 5.4f)
                }
            }
        }
        addDetail(polished) {
            for (i in 0 until 6) {
                val a = i * 60f
                bolt(0.367f, a, 0.008f, 0.275f, 0.283f)
                bolt(0.738f, a, 0.010f, 0.275f, 0.284f)
                // Visible machined fastener heads on the new inclined faces.
                val main = 90f + a
                bolt(0.388f, main, 0.010f, 0.354f, 0.366f, 6)
                bolt(0.773f, main, 0.016f, 0.409f, 0.430f, 6)
            }
            for (a in listOf(90f, 270f)) {
                for (side in listOf(-1f, 1f)) {
                    bolt(0.811f, a + side * 3.0f,
                        0.010f, 0.376f, 0.390f)
                }
            }
        }
        addDetail(core, 1f) {
            for (a in listOf(90f, 270f)) {
                // Tiny inset status light in each fixed socket.
                ring(0.795f, 0.012f, 0.005f, 0.380f,
                    a - 2.2f, 4.4f)
            }
        }
        // Raised, fixed bearing saddles at twelve and six o'clock.
        // Their own housings remain stationary while the orbital rings rotate.
        // All coordinates are in the same local space as the core arms.
        fun MeshBuilder.block(
            angle: Float, inner: Float, outer: Float,
            halfWidth: Float, offset: Float,
            back: Float, front: Float, bevel: Float = 0.006f,
            slope: Float = 0f
        ) {
            solid(
                arrayOf(
                    floatArrayOf(inner, offset - halfWidth),
                    floatArrayOf(outer, offset - halfWidth),
                    floatArrayOf(outer, offset + halfWidth),
                    floatArrayOf(inner, offset + halfWidth)
                ), angle, back, front, bevel, slope
            )
        }

        // A stepped cylindrical housing: rear flange, middle shoulder,
        // recessed annular channels and exposed front machining.
        addDetail(dark) {
            ring(0.876f, 0.034f, 0.105f, 0.015f)
            ring(0.774f, 0.023f, 0.069f, 0.076f)
            ring(0.391f, 0.016f, 0.039f, 0.120f)
        }
        addDetail(steel) {
            ring(0.901f, 0.012f, 0.072f, 0.055f)
            ring(0.871f, 0.020f, 0.040f, 0.118f)
            ring(0.762f, 0.017f, 0.031f, 0.160f)
            for (i in 0 until 24) {
                val a = i * 15f
                ring(0.848f, 0.023f, 0.035f,
                    0.174f, a + 1.7f, 7.6f)
            }
        }
        addDetail(dark) {
            ring(0.825f, 0.010f, 0.012f, 0.216f)
            for (i in 0 until 24) {
                val a = i * 15f
                ring(0.862f, 0.008f, 0.007f,
                    0.215f, a + 10f, 3.2f)
            }
        }
        addDetail(polished) {
            ring(0.894f, 0.005f, 0.012f, 0.138f)
            ring(0.750f, 0.005f, 0.008f, 0.195f)
            ring(0.386f, 0.004f, 0.008f, 0.166f)
            for (i in 0 until 12) {
                ring(0.867f, 0.007f, 0.012f,
                    0.215f, i * 30f + 4f, 13f)
            }
        }

        // Separate structural shoulders instead of extending the thin arms.
        addDetail(dark) {
            for (a in listOf(90f, 270f)) {
                solid(arrayOf(
                    floatArrayOf(0.782f, -0.068f),
                    floatArrayOf(0.832f, -0.112f),
                    floatArrayOf(0.948f, -0.112f),
                    floatArrayOf(0.971f, -0.077f),
                    floatArrayOf(0.971f, 0.077f),
                    floatArrayOf(0.948f, 0.112f),
                    floatArrayOf(0.832f, 0.112f),
                    floatArrayOf(0.782f, 0.068f)
                ), a, 0.160f, 0.407f, 0.018f)
            }
        }
        addDetail(titanium) {
            for (a in listOf(90f, 270f)) {
                // Thick silver cheeks on either side of the recessed channel.
                for (side in listOf(-1f, 1f)) {
                    solid(arrayOf(
                        floatArrayOf(0.797f, side * 0.046f),
                        floatArrayOf(0.832f, side * 0.055f),
                        floatArrayOf(0.958f, side * 0.055f),
                        floatArrayOf(0.958f, side * 0.090f),
                        floatArrayOf(0.832f, side * 0.106f),
                        floatArrayOf(0.797f, side * 0.075f)
                    ).let { if (side < 0f) it.reversedArray() else it },
                        a, 0.365f, 0.468f, 0.012f, -0.12f)
                }
                block(a, 0.792f, 0.825f, 0.047f, 0f,
                    0.405f, 0.453f)
                block(a, 0.947f, 0.969f, 0.078f, 0f,
                    0.398f, 0.454f)
            }
        }
        addDetail(dark) {
            for (a in listOf(90f, 270f)) {
                // Recessed bed for the two discrete energy windows.
                block(a, 0.828f, 0.945f, 0.050f, 0f,
                    0.405f, 0.427f)
            }
        }
        addDetail(core, 1f) {
            for (a in listOf(90f, 270f)) {
                block(a, 0.833f, 0.881f, 0.041f, 0f,
                    0.426f, 0.439f, 0.004f)
                block(a, 0.889f, 0.938f, 0.041f, 0f,
                    0.426f, 0.439f, 0.004f)
            }
        }
        addDetail(polished) {
            for (a in listOf(90f, 270f)) {
                for (side in listOf(-1f, 1f)) {
                    block(a, 0.839f, 0.951f, 0.005f, side * 0.066f,
                        0.461f, 0.481f, 0.003f, -0.12f)
                    bolt(0.823f, a + side * 5.3f, 0.010f,
                        0.476f, 0.489f, 6)
                }
            }
        }

        // Energized inner collar: two luminous tracks around the plasma
        // sphere, separated by machined dark metal and short radial gaps.
        // Dedicated high-energy material (emission 2), independent of
        // the chamber mask. Preserve gaps and the existing metal rims.
        addDetail(core, 2f) {
            for (i in 0 until 24) {
                val a = i * 15f
                ring(0.267f, 0.013f, 0.005f,
                    0.353f, a + 0.6f, 13.8f)
                ring(0.302f, 0.016f, 0.006f,
                    0.360f, a + 0.9f, 13.2f)
            }
            for (i in 0 until 12) {
                ring(0.335f, 0.009f, 0.005f,
                    0.347f, i * 30f + 3f, 24f)
            }
        }
        addDetail(polished) {
            // Fine raised rims bound the emissive tracks without covering
            // their faces or the original mounting hardware.
            ring(0.282f, 0.003f, 0.004f, 0.310f)
            ring(0.319f, 0.003f, 0.004f, 0.313f)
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
                Part(mesh(geometry), color, emission)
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
                0.012f, depth * 0.82f
            )

            ring(
                radius - width * 0.82f,
                0.012f, depth * 0.82f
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
                            a + span * (0.03f + j * 0.02f),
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
                    0.012f, 0.015f,
                    side * (depth + 0.012f)
                )

                ring(
                    radius - width * 0.90f,
                    0.012f, 0.015f,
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

        add(blue, if (radius < 1.30f) 2f else 1f) {

            for (side in listOf(-1f, 1f)) {

                for (i in 0 until sections) {

                    val a = i * span

                    for (j in 0 until 3) {

                        ring(
                            radius,
                            width * 0.43f,
                            0.009f,
                            side * (depth + 0.043f),
                            a + span * (0.16f + j * 0.21f),
                            span * 0.18f
                        )
                    }

                    ring(
                        radius + width * 0.68f,
                        0.004f, 0.004f,
                        side * (depth + 0.036f),
                        a + span * 0.15f,
                        span * 0.70f
                    )

                    ring(
                        radius - width * 0.68f,
                        0.004f, 0.004f,
                        side * (depth + 0.036f),
                        a + span * 0.15f,
                        span * 0.70f
                    )
                }
            }
        }

        // The innermost mechanical orbit needs illuminated outer-facing
        // tiles, not only panels on its two flat annular faces. They remain
        // visible when that orbit is viewed edge-on, as in the reference.
        if (radius < 1.30f) {
            val surface = radius + width
            add(dark) {
                for (i in 0 until sections) {
                    ring(surface + 0.004f, 0.012f, depth * 0.65f,
                        0f, i * span + span * 0.11f, span * 0.78f)
                }
            }
            add(steel) {
                for (i in 0 until sections) {
                    val a = i * span
                    ring(surface + 0.014f, 0.010f, depth * 0.64f,
                        0f, a + span * 0.03f, span * 0.08f)
                    for (j in 0 until 3) {
                        ring(surface + 0.014f, 0.010f, depth * 0.64f,
                            0f, a + span * (0.32f + j * 0.21f),
                            span * 0.035f)
                    }
                }
            }
            add(polished) {
                for (side in listOf(-1f, 1f)) {
                    ring(surface + 0.016f, 0.009f, 0.008f,
                        side * depth * 0.77f)
                }
            }
            add(floatArrayOf(0.12f, 1.30f, 1.38f), 2f) {
                for (i in 0 until sections) {
                    val a = i * span
                    for (j in 0 until 3) {
                        ring(surface + 0.012f, 0.009f, depth * 0.52f,
                            0f, a + span * (0.13f + j * 0.21f),
                            span * 0.18f)
                    }
                }
            }
        }

        val glowWidth = width + 0.095f

        val glow = mesh {
            annulus(radius, glowWidth, depth + 0.055f)
            annulus(radius, glowWidth, -depth - 0.055f)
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

        val radialWidth = 0.048f

        val surface = Part(
            mesh {
                ribbon(radius, width)
            },
            hologramBlue,
            0.25f
        )

        val faces = Part(
            mesh {
                annulus(radius, radialWidth, width)
                annulus(radius, radialWidth, -width)
            },
            hologramFace,
            0.65f
        )

        val edges = Part(
            mesh {

                for (side in listOf(-1f, 1f)) {

                    annulus(
                        radius + radialWidth,
                        0.003f,
                        side * width
                    )

                    annulus(
                        radius - radialWidth,
                        0.003f,
                        side * width
                    )

                    ribbon(
                        radius + 0.001f,
                        0.0035f,
                        side * width
                    )

                    ribbon(
                        radius + 0.002f,
                        0.002f,
                        side * width * 0.55f
                    )
                }
            },
            hologramEdge,
            1f
        )

        val markers = Part(
            mesh {

                for (i in 0 until 24) {

                    val a = i * 15f

                    ribbon(
                        radius + 0.003f,
                        width * 0.18f,
                        0f,
                        a + 2f,
                        4.5f
                    )

                    for (side in listOf(-1f, 1f)) {

                        ribbon(
                            radius + 0.003f,
                            width * 0.085f,
                            side * width * 0.76f,
                            a + 1.2f,
                            2.5f
                        )

                        ring(
                            radius,
                            radialWidth * 0.70f,
                            0.0015f,
                            side * (width + 0.001f),
                            a + 1f,
                            2.5f
                        )
                    }
                }

                for (i in 0 until 72) {

                    ribbon(
                        radius + 0.003f,
                        width * 0.06f,
                        0f,
                        i * 5f,
                        0.5f
                    )
                }
            },
            hologramEdge,
            1f
        )

        val glowWidth = 0.17f

        val glow = mesh {
            annulus(radius, glowWidth, width)
            annulus(radius, glowWidth, -width)
        }

        return Orbit(
            listOf(surface, faces, edges, markers),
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

    // MECHANICAL OUTER FRAME 6.0

    private fun createOuterFrame(): List<Part> {

        val parts = mutableListOf<Part>()

        fun add(
            color: FloatArray,
            emission: Float = 0f,
            geometry: MeshBuilder.() -> Unit
        ) {
            parts.add(
                Part(mesh(geometry), color, emission)
            )
        }

        // Wielowarstwowa konstrukcja nosna.

        add(dark) {

            ring(2.33f, 0.105f, 0.075f, -0.025f)
            ring(2.18f, 0.025f, 0.045f, -0.015f)
            ring(2.43f, 0.014f, 0.030f, -0.025f)
            ring(2.25f, 0.019f, 0.035f, 0.025f)

            for (i in 0 until 24) {

                brace(
                    i * 15f,
                    2.17f, 2.40f,
                    0.024f, 0.048f,
                    -0.06f, 0.075f
                )
            }
        }

        // Segmentowe panele obudowy.

        add(steel) {

            for (i in 0 until 24) {

                val a = i * 15f

                ring(
                    2.33f, 0.087f, 0.027f,
                    0.065f, a + 1f, 12.5f
                )

                ring(
                    2.18f, 0.018f, 0.015f,
                    0.045f, a + 1.5f, 11f
                )

                ring(
                    2.43f, 0.013f, 0.015f,
                    0.035f, a + 0.5f, 13f
                )
            }
        }

        // Profilowane laczniki konstrukcyjne.

        add(titanium) {

            for (i in 0 until 12) {

                val a = i * 30f

                brace(
                    a,
                    2.16f, 2.41f,
                    0.025f, 0.042f,
                    0.045f, 0.125f
                )

                ring(
                    2.33f,
                    0.066f,
                    0.018f,
                    0.095f,
                    a + 4f,
                    6f
                )

                ring(
                    2.33f,
                    0.066f,
                    0.018f,
                    0.095f,
                    a + 19f,
                    6f
                )
            }
        }

        // Zaglebienia i szczeliny techniczne.

        add(dark) {

            for (i in 0 until 24) {

                val a = i * 15f

                ring(
                    2.33f,
                    0.040f,
                    0.008f,
                    0.117f,
                    a + 4.5f,
                    4.5f
                )

                ring(
                    2.39f,
                    0.009f,
                    0.006f,
                    0.098f,
                    a + 2f,
                    10f
                )

                for (j in 0 until 4) {

                    ring(
                        2.28f,
                        0.024f,
                        0.004f,
                        0.099f,
                        a + 1.8f + j * 0.8f,
                        0.35f
                    )
                }
            }

            for (i in 0 until 12) {

                bolt(
                    2.36f,
                    i * 30f,
                    0.027f,
                    0.124f,
                    0.137f,
                    12
                )
            }
        }

        // Cienkie polerowane krawedzie.

        add(polished, 0.015f) {

            ring(2.427f, 0.005f, 0.006f, 0.059f)
            ring(2.249f, 0.005f, 0.007f, 0.075f)
            ring(2.173f, 0.005f, 0.006f, 0.065f)

            for (i in 0 until 12) {

                val a = i * 30f

                bolt(
                    2.36f,
                    a,
                    0.015f,
                    0.137f,
                    0.155f
                )

                for (side in listOf(-1f, 1f)) {

                    brace(
                        a + side * 0.8f,
                        2.20f, 2.39f,
                        0.004f, 0.006f,
                        0.120f, 0.132f
                    )
                }
            }

            for (i in 0 until 24) {

                ring(
                    2.405f,
                    0.004f,
                    0.007f,
                    0.101f,
                    i * 15f + 2f,
                    9f
                )
            }
        }

        // Delikatna skala diagnostyczna.

        add(frameDim, 1f) {

            ring(2.158f, 0.003f, 0.003f, 0.047f)

            for (i in 0 until 180) {

                val major = i % 5 == 0

                ring(
                    2.205f,
                    if (major) 0.016f else 0.007f,
                    0.0025f,
                    0.077f,
                    i * 2f,
                    if (major) 0.40f else 0.23f
                )
            }
        }

        // Segmenty energetyczne obudowy.

        add(frameBlue, 1f) {

            for (i in 0 until 24) {

                val a = i * 15f

                ring(
                    2.33f,
                    0.026f,
                    0.005f,
                    0.130f,
                    a + 5f,
                    3.5f
                )

                ring(
                    2.181f,
                    0.006f,
                    0.003f,
                    0.065f,
                    a + 2f,
                    8f
                )

                ring(
                    2.412f,
                    0.004f,
                    0.003f,
                    0.074f,
                    a + 1.5f,
                    9f
                )
            }

            for (i in 0 until 12) {

                val a = i * 30f

                ring(
                    2.205f,
                    0.020f,
                    0.003f,
                    0.084f,
                    a - 0.3f,
                    0.6f
                )
            }
        }

        return parts
    }

    // CINEMATIC HUD BACKGROUND 1.0
    private fun createBackgroundHud(): List<Part> {
        val guides = mesh {
            hudArc(2.04f, 0.003f, 0f, 360f)
            hudArc(2.48f, 0.003f, 0f, 360f)
            hudArc(2.58f, 0.004f, 0f, 360f)
            hudArc(2.72f, 0.003f, 0f, 360f)
            hudArc(2.94f, 0.003f, 0f, 360f)

            for (i in 0 until 12) {
                val a = i * 30f
                hudArc(2.85f, 0.005f, a + 3f, 24f)
                hudArc(3.12f, 0.006f, a + 6f, 18f)
            }
        }

        val ticks = mesh {
            for (i in 0 until 240) {
                val major = i % 10 == 0
                val a = i * 1.5f
                hudArc(
                    2.65f,
                    if (major) 0.025f else 0.010f,
                    a,
                    if (major) 0.42f else 0.25f
                )
            }
            for (i in 0 until 120) {
                val a = i * 3f
                hudArc(
                    2.12f,
                    if (i % 5 == 0) 0.015f else 0.006f,
                    a, 0.30f
                )
            }
            for (i in 0 until 8) {
                val a = i * 45f
                hudArc(2.99f, 0.008f, a + 2f, 25f)
                hudArc(3.04f, 0.004f, a + 5f, 20f)
            }
        }

        val accents = mesh {
            for (i in 0 until 12) {
                val a = i * 30f
                hudArc(2.76f, 0.009f, a + 3f, 12f)
                hudArc(2.76f, 0.004f, a + 17f, 3f)
                hudArc(2.52f, 0.006f, a + 20f, 5f)
            }
            for (i in 0 until 8) {
                val a = i * 45f
                hudArc(3.00f, 0.010f, a + 8f, 15f)
                hudArc(3.09f, 0.004f, a + 25f, 5f)
            }
        }

        return listOf(
            Part(guides, floatArrayOf(0.008f, 0.10f, 0.18f), 1f),
            Part(ticks, floatArrayOf(0.012f, 0.24f, 0.36f), 1f),
            Part(accents, floatArrayOf(0.035f, 0.48f, 0.76f), 1f)
        )
    }

    override fun onSurfaceChanged(
        gl: GL10?,
        width: Int,
        height: Int
    ) {
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)

        GLES20.glViewport(0, 0, w, h)

        bloom.resize(w, h)

        val aspect = w.toFloat() / h.toFloat()
        // Preserve magnification at z=0 while using a closer perspective camera.
        val halfY = (0.35f * 6.4f / 5.4f) * maxOf(1f, 1f / aspect)
        val halfX = halfY * aspect

        Matrix.frustumM(
            projection, 0,
            -halfX, halfX,
            -halfY, halfY,
            1f, 30f
        )
    }

    override fun onDrawFrame(gl: GL10?) {

        val now = SystemClock.elapsedRealtime()

        val delta =
            ((now - previousTime) / 1000f)
                .coerceIn(0f, 0.05f)

        previousTime = now
        elapsed = (elapsed + delta) % 3600f

        updateCore(delta)

        val bloomActive = bloom.beginScene()

        GLES20.glClear(
            GLES20.GL_COLOR_BUFFER_BIT or
                GLES20.GL_DEPTH_BUFFER_BIT
        )

        GLES20.glUseProgram(program)

        GLES20.glUniform3f(
            uCore, core[0], core[1], core[2]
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

        // A separate stationary layer behind the mechanical frame.
        Matrix.setIdentityM(model, 0)
        Matrix.translateM(model, 0, 0f, 0f, -1.12f)

        for (part in backgroundHud) {
            draw(part.mesh, part.color, part.emission, 8f)
        }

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
            drawPart(part, coreSurface = true)
        }

        Matrix.translateM(model, 0, 0f, 0f, 0.62f)
        draw(energySphere, core, 1f, 2f)

        beginAdditive()

        for (orbit in orbits) {

            orientOrbit(orbit)

            GLES20.glUniform1f(
                uGlowRadius,
                orbit.radius
            )

            GLES20.glUniform1f(
                uGlowWidth,
                orbit.width
            )

            if (orbit.holographic) {

                for (part in orbit.parts) {

                    val mode = when {
                        part.emission < 0.5f -> 6f
                        part.emission < 0.9f -> 7f
                        else -> 3f
                    }

                    draw(
                        part.mesh,
                        part.color,
                        part.emission,
                        mode
                    )
                }
            }

            draw(
                orbit.glow,
                if (!orbit.holographic && orbit.radius < 1.30f)
                    innerOrbitGlow else glowBlue,
                1f,
                4f
            )
        }

        orientFrame()

        GLES20.glUniform1f(uGlowRadius, 2.33f)
        GLES20.glUniform1f(uGlowWidth, 0.16f)

        draw(
            outerGlow,
            glowBlue,
            1f,
            4f
        )

        orientCore()

        Matrix.translateM(
            model, 0,
            0f, 0f, 1.00f
        )

        // Local additive glow, positioned just above the illuminated
        // collar. Depth testing remains enabled, preserving orbit occlusion.
        GLES20.glUniform1f(uGlowRadius, 0.302f)
        GLES20.glUniform1f(uGlowWidth, 0.105f)
        draw(innerCollarGlow, core, 1.65f, 4f)

        draw(energyHalo, core, 1f, 1f)

        // Fixed, camera-facing optical diffraction. This is a subtle
        // image-space approximation, not an additional physical ring.
        // Additive blending is already active with depth writes disabled.
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        try {
            draw(opticalGlare, core, 1f, 9f)
        } finally {
            GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        }

        endAdditive()

        if (bloomActive) {
            bloom.finishScene(0.65f)
        }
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
            Math.toRadians(orbit.axis.toDouble())

        Matrix.rotateM(
            model, 0,
            (orbit.initial + elapsed * orbit.speed) % 360f,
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

        val target = if (speaking) 1f else 0f
        val step = delta * 4f

        speechBlend = when {

            speechBlend < target ->
                minOf(target, speechBlend + step)

            speechBlend > target ->
                maxOf(target, speechBlend - step)

            else -> speechBlend
        }

        core[0] = 0.025f + 0.975f * speechBlend
        core[1] = 0.76f - 0.72f * speechBlend
        core[2] = 1f - 0.98f * speechBlend

        innerOrbitGlow[0] = 0.008f + 0.412f * speechBlend
        innerOrbitGlow[1] = 0.22f - 0.195f * speechBlend
        innerOrbitGlow[2] = 0.42f - 0.412f * speechBlend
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

    private fun drawPart(part: Part, coreSurface: Boolean = false) {

        val roughness = when {

            part.color === polished -> 0.20f
            part.color === titanium -> 0.28f
            part.color === steel -> 0.39f
            part.color === dark -> 0.72f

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
            if (coreSurface) 0.25f else 0f,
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
            vm, 0, view, 0, model, 0
        )

        Matrix.multiplyMM(
            mvp, 0, projection, 0, vm, 0
        )

        GLES20.glUniformMatrix4fv(
            uMvp, 1, false, mvp, 0
        )

        GLES20.glUniformMatrix4fv(
            uModel, 1, false, model, 0
        )

        GLES20.glUniform3f(
            uColor, color[0], color[1], color[2]
        )

        GLES20.glUniform1f(uEmission, emission)
        GLES20.glUniform1f(uMode, mode)
        GLES20.glUniform1f(uCoreDome, if (mode == 0.25f) 1f else 0f)
        GLES20.glUniform1f(uRoughness, roughness)
        GLES20.glUniform1f(uMetallic, metallic)

        val buffer = mesh.buffer

        buffer.position(0)

        GLES20.glVertexAttribPointer(
            aPosition, 3,
            GLES20.GL_FLOAT,
            false, 24, buffer
        )

        GLES20.glEnableVertexAttribArray(aPosition)

        buffer.position(3)

        GLES20.glVertexAttribPointer(
            aNormal, 3,
            GLES20.GL_FLOAT,
            false, 24, buffer
        )

        GLES20.glEnableVertexAttribArray(aNormal)

        GLES20.glDrawArrays(
            GLES20.GL_TRIANGLES, 0, mesh.count
        )

        GLES20.glDisableVertexAttribArray(aPosition)
        GLES20.glDisableVertexAttribArray(aNormal)
    }

    private fun compile(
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
            status, 0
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
            status, 0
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
            uniform float uCoreDome;

            varying mediump vec3 vNormal;
            varying mediump vec3 vWorld;
            varying mediump vec3 vLocal;
            varying mediump vec3 vTangent;

            void main() {

                // Convex stationary core: the collar and central arms
                // protrude toward the camera. Preserve undeformed local
                // coordinates for material masks and chamber shading.
                vec3 position = aPosition;
                vec3 normal = aNormal;
                if (uCoreDome > 0.5) {
                    float r = length(position.xy);
                    float t = clamp((r - 0.23) / 0.71, 0.0, 1.0);
                    float lift = 0.62 * (1.0 - t * t * (3.0 - 2.0 * t));
                    float slope = -0.62 * 6.0 * t * (1.0 - t) / 0.71;
                    vec2 gradient = slope * position.xy / max(r, 0.0001);
                    position.z += lift;
                    normal.xy -= gradient * normal.z;
                }
                vWorld = (uModel * vec4(position, 1.0)).xyz;
                vLocal = aPosition;
                vNormal = normalize(
                    (uModel * vec4(normal, 0.0)).xyz
                );

                vec3 tangent =
                    vec3(-aPosition.y, aPosition.x, 0.0);

                vTangent =
                    (uModel * vec4(tangent, 0.0)).xyz;

                gl_Position =
                    uMvp * vec4(position, 1.0);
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

            vec3 fresnelSchlick(
                float cosine,
                vec3 f0
            ) {
                return f0 +
                    (1.0 - f0) *
                    pow(
                        1.0 - clamp(cosine, 0.0, 1.0),
                        5.0
                    );
            }

            float distributionGGX(
                vec3 n,
                vec3 h,
                float roughness
            ) {

                float a = roughness * roughness;
                float a2 = a * a;
                float nh = max(dot(n, h), 0.0);

                float denominator =
                    nh * nh * (a2 - 1.0) + 1.0;

                return a2 / max(
                    PI * denominator * denominator,
                    0.0001
                );
            }

            float geometrySchlick(
                float nv,
                float roughness
            ) {
                float r = roughness + 1.0;
                float k = r * r / 8.0;

                return nv / max(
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

                float nv = max(dot(n, v), 0.0);
                float nl = max(dot(n, l), 0.0);

                return
                    geometrySchlick(nv, roughness) *
                    geometrySchlick(nl, roughness);
            }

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
                vec3 h = sum / max(length(sum), 0.001);

                float nv = max(dot(n, v), 0.0);
                float nl = max(dot(n, l), 0.0);

                float d =
                    distributionGGX(n, h, roughness);

                float g =
                    geometrySmith(n, v, l, roughness);

                vec3 f = fresnelSchlick(
                    max(dot(h, v), 0.0),
                    f0
                );

                vec3 specular =
                    (d * g * f) /
                    max(4.0 * nv * nl, 0.001);

                vec3 kd =
                    (1.0 - f) * (1.0 - metallic);

                vec3 diffuse = kd * base / PI;

                return
                    (diffuse + specular) *
                    radiance * nl;
            }

            // Analytic studio environment: narrow softboxes and dark
            // intervals, rather than a broad uniform blue reflection.
            float reflectionBand(float x, float center, float width, float feather) {
                return 1.0 - smoothstep(width, width + feather, abs(x - center));
            }

            vec3 environmentLight(
                vec3 reflection,
                float roughness
            ) {
                float feather = mix(0.035, 0.24, roughness * roughness);
                float front = smoothstep(-0.15, 0.45, reflection.z);
                float keyPanel = reflectionBand(reflection.x, 0.38, 0.13, feather) *
                    reflectionBand(reflection.y, 0.27, 0.57, feather);
                float strip = reflectionBand(reflection.y, -0.46, 0.038, feather) *
                    reflectionBand(reflection.x, -0.12, 0.72, feather);
                float coolPanel = reflectionBand(reflection.x, -0.57, 0.08, feather) *
                    reflectionBand(reflection.y, 0.10, 0.43, feather);
                float rearStrip = reflectionBand(reflection.y, 0.62, 0.055, feather) *
                    reflectionBand(reflection.z, -0.22, 0.54, feather);
                float gloss = mix(1.0, 0.58, roughness * roughness);

                vec3 environment = vec3(0.006, 0.010, 0.017);
                environment += vec3(2.05, 2.12, 2.22) * keyPanel * front * gloss;
                environment += vec3(1.15, 1.25, 1.40) * strip * front * gloss;
                environment += vec3(0.12, 0.42, 0.72) * coolPanel * front;
                environment += vec3(0.46, 0.60, 0.82) * rearStrip;
                return environment;
            }

            // Static plasma filaments: three intersecting curved bands
            // on a unit sphere, with brighter junctions.
            float energyLine(float value) {
                return 1.0 - smoothstep(
                    0.045, 0.20, abs(sin(value))
                );
            }

            vec2 plasmaNetwork(vec3 p) {
                float a = energyLine(
                    dot(p, vec3(0.94, 0.18, 0.30)) * 10.5 +
                    0.28 * sin(p.y * 8.0 + p.z * 3.0)
                );
                float b = energyLine(
                    dot(p, vec3(-0.45, 0.86, 0.24)) * 10.5 +
                    0.28 * sin(p.x * 8.0 - p.z * 4.0)
                );
                float c = energyLine(
                    dot(p, vec3(0.46, 0.78, -0.42)) * 10.5 +
                    0.22 * sin(p.z * 9.0 + p.x * 3.0)
                );
                return vec2(
                    max(a, max(b, c)),
                    max(a * b, max(b * c, a * c))
                );
            }

            float hologramLine(float value) {

                return 1.0 -
                    smoothstep(
                        0.055,
                        0.24,
                        abs(sin(value))
                    );
            }

            void main() {

                // Mode 9: fixed, camera-facing diffraction and soft glare.
                // No time dependency: the only color change follows speech.
                if (uMode > 8.5) {
                    vec2 p = vLocal.xy;
                    float r = length(p);
                    float fade = 1.0 - smoothstep(1.70, 2.60, r);
                    float vertical = exp(-abs(p.x) * 112.0) *
                        exp(-abs(p.y) * 1.90);
                    float verticalSoft = exp(-abs(p.x) * 23.0) *
                        exp(-abs(p.y) * 2.35);
                    float horizontal = exp(-abs(p.y) * 105.0) *
                        exp(-abs(p.x) * 3.8);
                    float horizontalSoft = exp(-abs(p.y) * 25.0) *
                        exp(-abs(p.x) * 4.8);
                    vec2 q = vec2(p.x + p.y, p.x - p.y) * 0.7071068;
                    float diagonal = exp(-abs(q.x) * 115.0 - abs(q.y) * 8.0) +
                        exp(-abs(q.y) * 115.0 - abs(q.x) * 8.0);
                    // Preserve filament detail in the already bright center.
                    float outside = smoothstep(0.055, 0.22, r);
                    float veil = exp(-r * r * 8.0);
                    vec3 tint = mix(uColor, vec3(1.0), 0.16);
                    vec3 glare = tint * (0.13 * vertical + 0.075 * horizontal +
                        0.025 * diagonal);
                    glare += uColor * (0.045 * verticalSoft +
                        0.018 * horizontalSoft + 0.014 * veil);
                    gl_FragColor = vec4(glare * fade * outside, 1.0);
                    return;
                }

                // Flat emissive HUD: no metallic shading or orbital grid.
                if (uMode > 7.5) {
                    gl_FragColor = vec4(uColor, 1.0);
                    return;
                }

                if (uMode > 5.5) {

                    vec3 n = normalize(vNormal);

                    vec3 v = normalize(
                        vec3(0.0, 0.0, 5.4) - vWorld
                    );

                    float facing =
                        clamp(
                            abs(dot(n, v)),
                            0.0,
                            1.0
                        );

                    float fresnel =
                        pow(1.0 - facing, 1.6);

                    float radial =
                        length(vLocal.xy);

                    float angle =
                        atan(
                            vLocal.y,
                            vLocal.x + 0.00001
                        );

                    float gridA =
                        hologramLine(angle * 60.0);

                    float coordinate;

                    if (uMode > 6.5) {

                        coordinate =
                            (radial - uGlowRadius) *
                            180.0;

                    } else {

                        coordinate =
                            vLocal.z * 85.0;
                    }

                    float gridB =
                        hologramLine(coordinate);

                    float grid =
                        max(gridA, gridB);

                    float major =
                        1.0 -
                        smoothstep(
                            0.04,
                            0.18,
                            abs(sin(angle * 12.0))
                        );

                    float panel =
                        smoothstep(
                            0.10,
                            0.35,
                            abs(sin(angle * 12.0))
                        );

                    float crossing =
                        gridA * gridB;

                    vec3 energy =
                        uColor *
                        (
                            0.09 +
                            grid * 0.60 +
                            major * 0.26 +
                            panel * 0.075
                        );

                    energy +=
                        vec3(0.012, 0.075, 0.135) *
                        crossing;

                    energy *=
                        0.78 + fresnel * 0.38;

                    gl_FragColor = vec4(
                        energy,
                        1.0
                    );

                    return;
                }

                if (uMode > 4.5) {

                    float r = length(vLocal.xy);

                    float haze = exp(-r * r * 0.45);
                    float offset = (r - 2.35) * 2.5;

                    float ringHaze =
                        exp(-offset * offset) * 0.65;

                    gl_FragColor = vec4(
                        uColor * (haze + ringHaze),
                        1.0
                    );

                    return;
                }

                if (uMode > 3.5) {

                    float r = length(vLocal.xy);

                    float d =
                        abs(r - uGlowRadius) /
                        max(uGlowWidth, 0.001);

                    float glow =
                        exp(-d * d * 5.0) *
                        (1.0 - smoothstep(0.55, 1.0, d));

                    gl_FragColor = vec4(
                        uColor * glow * 0.24 * uEmission,
                        1.0
                    );

                    return;
                }

                if (uMode > 0.5 && uMode < 1.5) {

                    vec2 p = vLocal.xy / 1.10;

                    float r = length(p);

                    float wide =
                        exp(-r * r * 14.0) * 0.09;

                    float narrow =
                        exp(-r * r * 105.0) * 0.18;

                    float horizontal =
                        exp(-abs(p.y) * 110.0) *
                        exp(-abs(p.x) * 5.5);

                    float vertical =
                        exp(-abs(p.x) * 110.0) *
                        exp(-abs(p.y) * 5.5);

                    float fade =
                        1.0 - smoothstep(0.70, 1.0, r);

                    gl_FragColor = vec4(
                        uColor *
                        (
                            wide + narrow +
                            (horizontal + vertical) * 0.025
                        ) * fade,
                        1.0
                    );

                    return;
                }

                vec3 n = normalize(vNormal);

                vec3 v = normalize(
                    vec3(0.0, 0.0, 5.4) - vWorld
                );

                float facing =
                    clamp(dot(n, v), 0.0, 1.0);

                if (uMode > 2.5) {

                    float fresnel = pow(
                        1.0 -
                        clamp(abs(dot(n, v)), 0.0, 1.0),
                        2.0
                    );

                    gl_FragColor = vec4(
                        uColor * (0.43 + fresnel * 0.38),
                        1.0
                    );

                    return;
                }

                if (uMode > 1.5) {

                    // Unit sphere: front and rear intersections of the
                    // viewing ray. The core is uniformly scaled, not rotated.
                    vec3 p = normalize(
                        vLocal - vec3(0.0, 0.0, 0.105)
                    );
                    float mu = clamp(dot(p, v), 0.0, 1.0);
                    vec3 q = normalize(p - 2.0 * mu * v);
                    vec2 front = plasmaNetwork(p);
                    vec2 rear = plasmaNetwork(q);

                    // Analytic approximation of light inside the sphere.
                    // A larger hot central volume, surrounded by a blue or
                    // red corona. Keep the outer filament paths visible.
                    float impact2 = max(1.0 - mu * mu, 0.0);
                    float nucleus = exp(-impact2 * 12.0);
                    float innerGlow = exp(-impact2 * 5.2) * mu;
                    float body = exp(-impact2 * 2.2) * mu;
                    float rim = pow(1.0 - mu, 3.0);
                    float transmission = 0.18 + 0.09 * mu;
                    vec3 filament = mix(uColor, vec3(1.0), 0.35);
                    float speakingTint = smoothstep(0.025, 1.0, uColor.r);
                    vec3 hotCenter = mix(vec3(0.96, 1.0, 1.0),
                        vec3(1.0, 0.83, 0.76), speakingTint);

                    vec3 energy = uColor * (
                        0.045 + 0.19 * body + 0.28 * innerGlow +
                        0.38 * rim
                    );
                    energy += filament * (
                        0.65 * front.x + transmission * rear.x
                    );
                    energy += mix(uColor, vec3(1.0), 0.72) * (
                        0.65 * front.y + 0.13 * rear.y
                    );
                    energy += uColor * innerGlow * 0.30;
                    energy += hotCenter * nucleus * 1.28;

                    gl_FragColor = vec4(
                        clamp(energy, 0.0, 1.0),
                        1.0
                    );
                    return;
                }

                // Mode 0.25 is reserved for the stationary mechanical core.
                // Orbital materials use mode 0.
                bool coreSurface = uMode > 0.1 && uMode < 0.5;

                if (uEmission > 1.50) {
                    // Dedicated energy collar and nearest mechanical orbit.
                    // Strong saturated edges feed the existing bloom, while
                    // the front faces approach the brightness of the nucleus.
                    vec3 tint = uColor / max(1.0, max(uColor.r,
                        max(uColor.g, uColor.b)));
                    float hot = coreSurface ? 0.64 : 0.29;
                    float speech = smoothstep(0.025, 1.0,
                        coreSurface ? uColor.r : uCore.r);
                    if (!coreSurface) {
                        // Emission > 1.5 outside the core identifies only
                        // the nearest mechanical orbit's luminous inserts.
                        tint = mix(tint, vec3(1.0, 0.04, 0.02), speech);
                    }
                    vec3 whiteHot = mix(vec3(0.92, 1.0, 1.0),
                        vec3(1.0, 0.38, 0.16), speech);
                    float highlight = clamp(hot * (0.50 + 0.50 * facing),
                        0.0, 1.0);
                    vec3 light = mix(tint, whiteHot, highlight);
                    light *= coreSurface ? 1.16 : 0.93;
                    gl_FragColor = vec4(clamp(light, 0.0, 1.0), 1.0);
                    return;
                }

                if (uEmission > 0.90) {
                    if (coreSurface) {
                        float radius = length(vLocal.xy);
                        float a = atan(vLocal.y, vLocal.x + 0.00001);
                        // Localized high-energy chamber bank. Only the
                        // recessed luminous faces are boosted, not the orbit
                        // rings, raised indicators or central plasma sphere.
                        float chamber = smoothstep(0.447, 0.459, radius) *
                            (1.0 - smoothstep(0.671, 0.683, radius)) *
                            (1.0 - smoothstep(0.062, 0.074, vLocal.z));
                        float innerHeat = 1.0 - smoothstep(0.475, 0.655, radius);
                        float panelCenter = smoothstep(0.54, 0.98, abs(sin(a * 6.0)));
                        // A fixed radial gradient and fine luminous texture
                        // make each chamber read as an energized volume.
                        // No time dependency: the core never pulses.
                        float filaments = 0.5 + 0.5 * cos(a * 144.0);
                        float heat = 0.44 + 0.30 * innerHeat +
                            0.08 * panelCenter + 0.035 * filaments;
                        float speech = smoothstep(0.025, 1.0, uColor.r);
                        vec3 hotTint = mix(
                            vec3(0.96, 1.0, 1.0),
                            vec3(1.0, 0.48, 0.30),
                            speech
                        );
                        vec3 panel = mix(uColor, hotTint, clamp(heat, 0.0, 1.0)) *
                            (0.93 + 0.07 * panelCenter);
                        vec3 indicator = uColor * 0.74 + vec3(0.025) * facing;
                        vec3 lit = mix(indicator, panel, chamber);
                        float mountWindow = smoothstep(0.405, 0.425, vLocal.z) *
                            smoothstep(0.825, 0.833, abs(vLocal.y)) *
                            (1.0 - smoothstep(0.942, 0.955, abs(vLocal.y))) *
                            (1.0 - smoothstep(0.040, 0.052, abs(vLocal.x)));
                        vec3 mountLight = mix(uColor, hotTint, 0.48);
                        lit = mix(lit, mountLight, mountWindow);

                        // Bright white-blue (or warm red) inner collar. Only
                        // emissive surfaces at the immediate plasma boundary
                        // are affected; no changes to the chamber bank.
                        float collar = smoothstep(0.245, 0.252, radius) *
                            (1.0 - smoothstep(0.339, 0.351, radius)) *
                            smoothstep(0.282, 0.325, vLocal.z);
                        float collarDetail = 0.5 + 0.5 * cos(a * 24.0);
                        vec3 collarHot = mix(vec3(0.86, 1.0, 1.0),
                            vec3(1.0, 0.62, 0.42), speech);
                        vec3 collarTint = mix(uColor, collarHot,
                            0.70 + 0.20 * collarDetail);
                        lit = mix(lit, collarTint, collar);
                        gl_FragColor = vec4(clamp(lit, 0.0, 1.0), 1.0);
                        return;
                    }

                    // Keep the surrounding emissive panels below clipping.
                    vec3 energy = uColor * 0.46;

                    float shine =
                        pow(facing, 8.0);

                    energy += vec3(0.045) * shine;

                    gl_FragColor = vec4(
                        clamp(energy, 0.0, 1.0),
                        1.0
                    );

                    return;
                }

                float radial =
                    length(vLocal.xy);

                float angle = atan(
                    vLocal.y,
                    vLocal.x + 0.00001
                );

                float scratches = sin(
                    radial * 310.0 +
                    sin(angle * 17.0) * 0.4 +
                    vLocal.z * 36.0
                );

                float micro = sin(
                    radial * 142.0 +
                    vLocal.z * 84.0
                );

                float brush =
                    scratches * 0.65 + micro * 0.35;

                vec3 tangent =
                    vTangent - n * dot(vTangent, n);

                tangent /= max(length(tangent), 0.001);

                n = normalize(
                    n +
                    tangent *
                    brush *
                    0.013 *
                    uMetallic
                );

                float roughness = clamp(
                    uRoughness + brush * 0.018,
                    0.20,
                    0.95
                );

                vec3 base = max(
                    uColor * (0.98 + brush * 0.02),
                    vec3(0.001)
                );

                vec3 f0 = mix(
                    vec3(0.04),
                    base,
                    uMetallic
                );

                vec3 key =
                    normalize(vec3(3.0, 5.0, 7.0));

                vec3 fill =
                    normalize(vec3(-5.0, -2.0, 3.0));

                vec3 rimLight =
                    normalize(vec3(0.5, -4.0, 1.0));

                vec3 result = directLight(
                    n, v, key,
                    vec3(3.25, 3.35, 3.50),
                    base, f0,
                    roughness, uMetallic
                );

                result += directLight(
                    n, v, fill,
                    vec3(0.22, 0.55, 1.05),
                    base, f0,
                    roughness, uMetallic
                );

                result += directLight(
                    n, v, rimLight,
                    vec3(0.24, 0.48, 0.82),
                    base, f0,
                    roughness, uMetallic
                );

                vec3 reflected = reflect(-v, n);

                vec3 env = environmentLight(
                    reflected, roughness
                );

                float nv = max(dot(n, v), 0.0);

                vec3 fresnel =
                    fresnelSchlick(nv, f0);

                result +=
                    env *
                    fresnel *
                    (0.92 - roughness * 0.50);

                result +=
                    base * vec3(0.015, 0.025, 0.04);

                vec3 toCore =
                    vec3(0.0, 0.0, 0.8265) - vWorld;

                float distanceSquared =
                    dot(toCore, toCore);

                vec3 coreDirection =
                    toCore /
                    max(sqrt(distanceSquared), 0.001);

                float attenuation =
                    1.0 /
                    (1.0 + distanceSquared * 4.0);

                float coreDiffuse =
                    max(dot(n, coreDirection), 0.0);

                result +=
                    uCore *
                    attenuation *
                    (0.025 + coreDiffuse * 0.35) *
                    (0.2 + base);

                if (coreSurface) {
                    // Geometric approximation of ambient occlusion, limited
                    // to the recessed mechanical core, not actual ray tracing.
                    float raised = smoothstep(0.05, 0.28, vLocal.z);
                    float chamberBand = smoothstep(0.38, 0.45, radial) *
                        (1.0 - smoothstep(0.72, 0.79, radial));
                    float recess = chamberBand * (1.0 - raised);
                    float occlusion = 1.0 - 0.52 * recess;
                    result *= occlusion;

                    // Neutral reflection on exposed machined edges, and
                    // colored illumination from the nearby chamber bank.
                    float bevel = 1.0 - abs(n.z);
                    float edgeLight = smoothstep(0.10, 0.78, bevel);
                    float exposed = raised * edgeLight;
                    vec3 accent = vec3(0.78, 0.86, 1.0) *
                        exposed * base * (0.14 + 0.23 * uMetallic);
                    float chamberDistance = abs(radial - 0.56);
                    float bounce = exp(-chamberDistance * 9.0) *
                        (0.30 + 0.70 * edgeLight) *
                        (0.25 + 0.75 * raised);
                    result += accent;
                    // Limit the extra chamber light to nearby metal bevels.
                    result += uCore * bounce * base *
                        (0.16 + 0.34 * chamberBand * edgeLight);

                    // Local light reflected by the metallic collar and the
                    // inner tips of the supports. The outer rings and the
                    // chamber faces keep their previous illumination.
                    float collarDistance = abs(radial - 0.303);
                    float collarBounce = exp(-collarDistance * 19.0) *
                        smoothstep(0.16, 0.29, vLocal.z) *
                        (1.0 - smoothstep(0.39, 0.44, radial));
                    result += uCore * collarBounce *
                        (0.34 + 0.60 * edgeLight) *
                        (0.18 + 0.82 * base);

                    // Local strip reflection on the raised main arm faces.
                    // The low chamber ribs and orbital rings are excluded.
                    float mainAxis = abs(sin((angle - PI * 0.5) * 3.0));
                    float armMask = (1.0 - smoothstep(0.09, 0.27, mainAxis)) *
                        smoothstep(0.318, 0.365, vLocal.z) *
                        smoothstep(0.34, 0.40, radial) *
                        (1.0 - smoothstep(0.79, 0.83, radial));
                    float stripe = exp(-pow(abs(radial - 0.63) * 7.5, 2.0));
                    result += vec3(0.76, 0.85, 0.94) * base * uMetallic *
                        armMask * (0.10 + 0.36 * stripe) * facing;
                }

                vec3 color = toneMap(result);

                gl_FragColor = vec4(color, 1.0);
            }
        """
    }
    }
