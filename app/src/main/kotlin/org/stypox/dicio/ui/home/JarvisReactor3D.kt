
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

class JarvisReactor3D(
    context: Context
) : GLSurfaceView(context) {

    private val reactorRenderer = ReactorRenderer()

    init {

        setEGLContextClientVersion(2)

        setEGLConfigChooser(
            8, 8, 8, 8, 16, 0
        )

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
    val lights: ReactorMesh,
    val edges: ReactorMesh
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

        val bevel =
            minOf(
                halfWidth,
                halfDepth
            ) * 0.35f

        val w = halfWidth
        val d = halfDepth
        val b = bevel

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
            (sweep / 3f)
                .toInt()
                .coerceAtLeast(2)

        fun point(
            angle: Float,
            offset: FloatArray,
            normalR: Float,
            normalZ: Float
        ): Vertex3D {

            val rad =
                Math.toRadians(
                    angle.toDouble()
                )

            val c = cos(rad).toFloat()
            val s = sin(rad).toFloat()

            val r = radius + offset[0]

            return Vertex3D(

                x = r * c,

                y = r * s,

                z = centerZ + offset[1],

                nx = normalR * c,

                ny = normalR * s,

                nz = normalZ
            )
        }

        for (face in section.indices) {

            val p = section[face]

            val q =
                section[
                    (face + 1) % section.size
                ]

            val dr = q[0] - p[0]
            val dz = q[1] - p[1]

            val length =
                sqrt(dr * dr + dz * dz)
                    .coerceAtLeast(0.00001f)

            val normalR = dz / length
            val normalZ = -dr / length

            for (i in 0 until segments) {

                val a =
                    start +
                        sweep * i / segments

                val next =
                    start +
                        sweep * (i + 1) / segments

                quad(

                    point(
                        a, p,
                        normalR, normalZ
                    ),

                    point(
                        next, p,
                        normalR, normalZ
                    ),

                    point(
                        next, q,
                        normalR, normalZ
                    ),

                    point(
                        a, q,
                        normalR, normalZ
                    )
                )
            }
        }
    }

    fun sphere(
        radius: Float,
        latitude: Int = 24,
        longitude: Int = 48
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
                (
                    sin(theta) * cos(phi)
                ).toFloat()

            val y =
                cos(theta).toFloat()

            val z =
                (
                    sin(theta) * sin(phi)
                ).toFloat()

            return Vertex3D(

                x = x * radius,

                y = y * radius,

                z = z * radius,

                nx = x,

                ny = y,

                nz = z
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
            buffer = buffer,
            vertexCount = values.size / 6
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

    private lateinit var outerRing: RingAssembly

    private lateinit var middleRing: RingAssembly

    private lateinit var innerRing: RingAssembly

    private lateinit var coreHousing: RingAssembly

    private lateinit var coreFrame: RingAssembly

    private lateinit var energySphere: ReactorMesh

    private lateinit var energyHalo: ReactorMesh

    private lateinit var outerDetails: ReactorMesh

    private var startTime = 0L

    private var previousTime = 0L

    private var speechBlend = 0f

    private val steel =
        floatArrayOf(
            0.16f, 0.22f, 0.28f
        )

    private val titanium =
        floatArrayOf(
            0.32f, 0.40f, 0.48f
        )

    private val blue =
        floatArrayOf(
            0.025f, 0.68f, 1.0f
        )

    private val coreColor =
        FloatArray(3)

    override fun onSurfaceCreated(
        gl: GL10?,
        config: EGLConfig?
    ) {

        GLES20.glClearColor(
            0.008f,
            0.020f,
            0.035f,
            1f
        )

        GLES20.glEnable(
            GLES20.GL_DEPTH_TEST
        )

        GLES20.glDepthFunc(
            GLES20.GL_LEQUAL
        )

        GLES20.glDisable(
            GLES20.GL_CULL_FACE
        )

        program = createProgram()

        positionAttribute =
            GLES20.glGetAttribLocation(
                program,
                "aPosition"
            )

        normalAttribute =
            GLES20.glGetAttribLocation(
                program,
                "aNormal"
            )

        mvpUniform =
            GLES20.glGetUniformLocation(
                program,
                "uMvp"
            )

        modelUniform =
            GLES20.glGetUniformLocation(
                program,
                "uModel"
            )

        colorUniform =
            GLES20.glGetUniformLocation(
                program,
                "uColor"
            )

        emissionUniform =
            GLES20.glGetUniformLocation(
                program,
                "uEmission"
            )

        haloUniform =
            GLES20.glGetUniformLocation(
                program,
                "uHalo"
            )

        outerRing = createRing(

            radius = 1.67f,

            width = 0.105f,

            depth = 0.085f,

            sections = 18
        )

        middleRing = createRing(

            radius = 1.42f,

            width = 0.095f,

            depth = 0.065f,

            sections = 14
        )

        innerRing = createRing(

            radius = 1.17f,

            width = 0.085f,

            depth = 0.060f,

            sections = 12
        )

        coreHousing = createRing(

            radius = 0.84f,

            width = 0.130f,

            depth = 0.095f,

            sections = 10
        )

        coreFrame = createRing(

            radius = 0.53f,

            width = 0.065f,

            depth = 0.065f,

            sections = 8
        )

        energySphere =
            MeshBuilder().apply {

                sphere(
                    radius = 0.36f
                )

            }.build()

        energyHalo =
            MeshBuilder().apply {

                halo(0.70f)

            }.build()

        outerDetails =
            MeshBuilder().apply {

                for (i in 0 until 72) {

                    val angle = i * 5f

                    ring(

                        radius = 1.88f,

                        halfWidth =
                            if (i % 6 == 0)
                                0.023f
                            else
                                0.008f,

                        halfDepth = 0.008f,

                        start = angle,

                        sweep =
                            if (i % 6 == 0)
                                3.8f
                            else
                                1.2f
                    )
                }

            }.build()

        Matrix.setLookAtM(

            view,
            0,

            0f, 0f, 6.4f,

            0f, 0f, 0f,

            0f, 1f, 0f
        )

        startTime =
            SystemClock.elapsedRealtime()

        previousTime = startTime
    }

    override fun onSurfaceChanged(
        gl: GL10?,
        width: Int,
        height: Int
    ) {

        val safeWidth =
            width.coerceAtLeast(1)

        val safeHeight =
            height.coerceAtLeast(1)

        GLES20.glViewport(

            0,
            0,
            safeWidth,
            safeHeight
        )

        val aspect =
            safeWidth.toFloat() /
                safeHeight.toFloat()

        val halfY =
            0.36f *
                maxOf(1f, 1f / aspect)

        val halfX =
            halfY * aspect

        Matrix.frustumM(

            projection,
            0,

            -halfX,
            halfX,

            -halfY,
            halfY,

            1f,
            30f
        )
    }

    override fun onDrawFrame(
        gl: GL10?
    ) {

        val now =
            SystemClock.elapsedRealtime()

        val seconds =
            (
                (now - startTime) %
                    3_600_000L
            ) / 1000f

        val delta =
            (
                (now - previousTime) /
                    1000f
            ).coerceIn(0f, 0.05f)

        previousTime = now

        val target =
            if (speaking) 1f else 0f

        val step =
            delta * 4f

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

        // Niebieski rdzeń w stanie
        // czuwania i nasłuchiwania.
        // Czerwony tylko podczas mówienia.

        coreColor[0] =
            0.04f +
                0.96f * speechBlend

        coreColor[1] =
            0.72f -
                0.66f * speechBlend

        coreColor[2] =
            1f -
                0.97f * speechBlend

        GLES20.glClear(

            GLES20.GL_COLOR_BUFFER_BIT or
                GLES20.GL_DEPTH_BUFFER_BIT
        )

        GLES20.glUseProgram(program)

        GLES20.glUniform1f(
            haloUniform,
            0f
        )

        // Zewnętrzna podziałka holograficzna.

        orient(

            tiltX = 12f,

            tiltY = -8f,

            rotation = seconds * 2f
        )

        draw(
            outerDetails,
            blue,
            emission = 0.85f
        )

        // Trzy niezależne płaszczyzny obrotu.

        orient(

            tiltX = 68f,

            tiltY = 18f,

            rotation = seconds * 14f
        )

        drawRing(outerRing)

        orient(

            tiltX = -28f,

            tiltY = 70f,

            rotation = -seconds * 19f
        )

        drawRing(middleRing)

        orient(

            tiltX = 26f,

            tiltY = -35f,

            rotation = seconds * 23f
        )

        drawRing(innerRing)

        // Metaliczna obudowa rdzenia.

        orient(

            tiltX = 8f,

            tiltY = -12f,

            rotation = -seconds * 8f
        )

        drawRing(coreHousing)

        orient(

            tiltX = -14f,

            tiltY = 16f,

            rotation = seconds * 18f
        )

        drawRing(coreFrame)

        // Trójwymiarowy rdzeń energetyczny.

        Matrix.setIdentityM(
            model,
            0
        )

        draw(

            energySphere,

            coreColor,

            emission = 1f
        )

        // Poświata centralnego rdzenia.

        GLES20.glEnable(
            GLES20.GL_BLEND
        )

        GLES20.glBlendFunc(
            GLES20.GL_ONE,
            GLES20.GL_ONE
        )

        GLES20.glDepthMask(false)

        Matrix.setIdentityM(
            model,
            0
        )

        Matrix.translateM(

            model,
            0,

            0f,
            0f,
            0.38f
        )

        GLES20.glUniform1f(
            haloUniform,
            1f
        )

        draw(

            energyHalo,

            coreColor,

            emission = 1f
        )

        GLES20.glUniform1f(
            haloUniform,
            0f
        )

        GLES20.glDepthMask(true)

        GLES20.glDisable(
            GLES20.GL_BLEND
        )
    }

    private fun orient(
        tiltX: Float,
        tiltY: Float,
        rotation: Float
    ) {

        Matrix.setIdentityM(
            model,
            0
        )

        Matrix.rotateM(

            model,
            0,

            tiltX,

            1f, 0f, 0f
        )

        Matrix.rotateM(

            model,
            0,

            tiltY,

            0f, 1f, 0f
        )

        Matrix.rotateM(

            model,
            0,

            rotation % 360f,

            0f, 0f, 1f
        )
    }

    private fun createRing(
        radius: Float,
        width: Float,
        depth: Float,
        sections: Int
    ): RingAssembly {

        val metal =
            MeshBuilder().apply {

                ring(
                    radius = radius,
                    halfWidth = width,
                    halfDepth = depth
                )

            }.build()

        val lights =
            MeshBuilder().apply {

                val span =
                    360f / sections

                for (i in 0 until sections) {

                    val start =
                        i * span + span * 0.10f

                    val sweep =
                        span * 0.65f

                    ring(

                        radius = radius,

                        halfWidth = width * 0.55f,

                        halfDepth = 0.008f,

                        centerZ = depth + 0.006f,

                        start = start,

                        sweep = sweep
                    )

                    ring(

                        radius = radius,

                        halfWidth = width * 0.55f,

                        halfDepth = 0.008f,

                        centerZ = -depth - 0.006f,

                        start = start,

                        sweep = sweep
                    )
                }

            }.build()

        val edges =
            MeshBuilder().apply {

                for (side in listOf(-1f, 1f)) {

                    ring(

                        radius =
                            radius +
                                width * 0.87f,

                        halfWidth = 0.008f,

                        halfDepth = 0.010f,

                        centerZ =
                            side * depth
                    )

                    ring(

                        radius =
                            radius -
                                width * 0.87f,

                        halfWidth = 0.008f,

                        halfDepth = 0.010f,

                        centerZ =
                            side * depth
                    )
                }

            }.build()

        return RingAssembly(

            metal = metal,

            lights = lights,

            edges = edges
        )
    }

    private fun drawRing(
        ring: RingAssembly
    ) {

        draw(
            ring.metal,
            steel,
            emission = 0f
        )

        draw(
            ring.edges,
            titanium,
            emission = 0.05f
        )

        draw(
            ring.lights,
            blue,
            emission = 0.95f
        )
    }

    private fun draw(
        mesh: ReactorMesh,
        color: FloatArray,
        emission: Float
    ) {

        Matrix.multiplyMM(

            viewModel,
            0,

            view,
            0,

            model,
            0
        )

        Matrix.multiplyMM(

            mvp,
            0,

            projection,
            0,

            viewModel,
            0
        )

        GLES20.glUniformMatrix4fv(

            mvpUniform,
            1,
            false,
            mvp,
            0
        )

        GLES20.glUniformMatrix4fv(

            modelUniform,
            1,
            false,
            model,
            0
        )

        GLES20.glUniform3f(

            colorUniform,

            color[0],
            color[1],
            color[2]
        )

        GLES20.glUniform1f(
            emissionUniform,
            emission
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

        val shader =
            GLES20.glCreateShader(type)

        GLES20.glShaderSource(
            shader,
            source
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
                GLES20.glGetShaderInfoLog(
                    shader
                )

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

        GLES20.glAttachShader(
            result,
            vertex
        )

        GLES20.glAttachShader(
            result,
            fragment
        )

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
                GLES20.glGetProgramInfoLog(
                    result
                )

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

            varying vec3 vNormal;
            varying vec3 vPosition;
            varying vec3 vLocal;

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
            uniform float uEmission;
            uniform float uHalo;

            varying vec3 vNormal;
            varying vec3 vPosition;
            varying vec3 vLocal;

            void main() {

                if (uHalo > 0.5) {

                    float r =
                        length(vLocal.xy) / 0.70;

                    float glow =
                        pow(
                            max(1.0 - r, 0.0),
                            2.0
                        ) * 0.65;

                    gl_FragColor =
                        vec4(uColor * glow, 1.0);

                    return;
                }

                vec3 normal =
                    normalize(vNormal);

                vec3 light =
                    normalize(
                        vec3(3.0, 5.0, 7.0)
                    );

                vec3 viewer =
                    normalize(
                        vec3(0.0, 0.0, 6.4) -
                        vPosition
                    );

                vec3 halfway =
                    normalize(light + viewer);

                float diffuse =
                    max(
                        dot(normal, light),
                        0.0
                    );

                float specular =
                    pow(
                        max(
                            dot(normal, halfway),
                            0.0
                        ),
                        32.0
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

                vec3 metal =
                    uColor *
                    (0.25 + diffuse * 0.85) +
                    vec3(0.65) * specular +
                    vec3(0.05, 0.12, 0.18) *
                    rim;

                vec3 energy =
                    uColor *
                    (0.75 + diffuse * 0.25);

                vec3 finalColor =
                    mix(
                        metal,
                        energy,
                        uEmission
                    );

                gl_FragColor =
                    vec4(finalColor, 1.0);
            }
        """
    }
}
