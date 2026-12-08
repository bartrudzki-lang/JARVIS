package org.stypox.dicio.ui.home

import android.opengl.GLES20
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

internal class JarvisBloom {

    private data class Target(
        val framebuffer: Int,
        val texture: Int,
        val depth: Int,
        val width: Int,
        val height: Int
    )

    private class Program(
        val id: Int
    ) {

        val position =
            GLES20.glGetAttribLocation(
                id, "aPosition"
            )

        val uv =
            GLES20.glGetAttribLocation(
                id, "aUv"
            )

        val source =
            GLES20.glGetUniformLocation(
                id, "uSource"
            )

        val bloom =
            GLES20.glGetUniformLocation(
                id, "uBloom"
            )

        val step =
            GLES20.glGetUniformLocation(
                id, "uStep"
            )

        val strength =
            GLES20.glGetUniformLocation(
                id, "uStrength"
            )
    }

    private var scene: Target? = null
    private var bright: Target? = null
    private var ping: Target? = null
    private var pong: Target? = null

    private var extractProgram: Program? = null
    private var blurProgram: Program? = null
    private var compositeProgram: Program? = null

    private var surfaceWidth = 0
    private var surfaceHeight = 0

    private var ready = false
    private var capturing = false

    private var destinationFramebuffer = 0

    private val savedViewport = IntArray(4)
    private val framebufferQuery = IntArray(1)

    private val quad: FloatBuffer =
        ByteBuffer.allocateDirect(
            16 * 4
        )
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {

                put(
                    floatArrayOf(
                        -1f, -1f, 0f, 0f,
                         1f, -1f, 1f, 0f,
                        -1f,  1f, 0f, 1f,
                         1f,  1f, 1f, 1f
                    )
                )

                position(0)
            }

    fun resize(
        width: Int,
        height: Int
    ): Boolean {

        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)

        if (
            ready &&
            surfaceWidth == w &&
            surfaceHeight == h
        ) {
            return true
        }

        val previousFramebuffer = IntArray(1)
        val previousRenderbuffer = IntArray(1)

        GLES20.glGetIntegerv(
            GLES20.GL_FRAMEBUFFER_BINDING,
            previousFramebuffer,
            0
        )

        GLES20.glGetIntegerv(
            GLES20.GL_RENDERBUFFER_BINDING,
            previousRenderbuffer,
            0
        )

        release()

        surfaceWidth = w
        surfaceHeight = h

        return try {

            val maxTexture = IntArray(1)
            val maxRenderbuffer = IntArray(1)

            GLES20.glGetIntegerv(
                GLES20.GL_MAX_TEXTURE_SIZE,
                maxTexture,
                0
            )

            GLES20.glGetIntegerv(
                GLES20.GL_MAX_RENDERBUFFER_SIZE,
                maxRenderbuffer,
                0
            )

            check(
                w <= maxTexture[0] &&
                h <= maxTexture[0] &&
                w <= maxRenderbuffer[0] &&
                h <= maxRenderbuffer[0]
            ) {
                "Bloom framebuffer too large"
            }

            val bw = (w / 2)
                .coerceAtLeast(1)

            val bh = (h / 2)
                .coerceAtLeast(1)

            extractProgram = Program(
                createProgram(
                    VERTEX_SHADER,
                    EXTRACT_SHADER
                )
            )

            blurProgram = Program(
                createProgram(
                    VERTEX_SHADER,
                    BLUR_SHADER
                )
            )

            compositeProgram = Program(
                createProgram(
                    VERTEX_SHADER,
                    COMPOSITE_SHADER
                )
            )

            scene = createTarget(
                w,
                h,
                withDepth = true
            )

            bright = createTarget(
                bw,
                bh,
                withDepth = false
            )

            ping = createTarget(
                bw,
                bh,
                withDepth = false
            )

            pong = createTarget(
                bw,
                bh,
                withDepth = false
            )

            ready = true

            Log.i(
                TAG,
                "Bloom ready: ${w}x${h}"
            )

            true

        } catch (error: RuntimeException) {

            Log.w(
                TAG,
                "Bloom unavailable. Using direct rendering.",
                error
            )

            release()

            false

        } finally {

            GLES20.glBindFramebuffer(
                GLES20.GL_FRAMEBUFFER,
                previousFramebuffer[0]
            )

            GLES20.glBindRenderbuffer(
                GLES20.GL_RENDERBUFFER,
                previousRenderbuffer[0]
            )

            GLES20.glBindTexture(
                GLES20.GL_TEXTURE_2D,
                0
            )

            GLES20.glViewport(
                0,
                0,
                w,
                h
            )
        }
    }

    fun beginScene(): Boolean {

        val target = scene ?: return false

        if (!ready || capturing) {
            return false
        }

        GLES20.glGetIntegerv(
            GLES20.GL_FRAMEBUFFER_BINDING,
            framebufferQuery,
            0
        )

        destinationFramebuffer =
            framebufferQuery[0]

        GLES20.glGetIntegerv(
            GLES20.GL_VIEWPORT,
            savedViewport,
            0
        )

        GLES20.glBindFramebuffer(
            GLES20.GL_FRAMEBUFFER,
            target.framebuffer
        )

        GLES20.glViewport(
            0,
            0,
            target.width,
            target.height
        )

        GLES20.glEnable(
            GLES20.GL_DEPTH_TEST
        )

        GLES20.glDepthMask(true)

        GLES20.glDisable(
            GLES20.GL_BLEND
        )

        capturing = true

        return true
    }

    fun finishScene(
        strength: Float = 0.85f
    ) {

        if (!capturing) return

        try {

            val source = scene ?: return

            val extraction =
                bright ?: return

            val horizontal =
                ping ?: return

            val vertical =
                pong ?: return

            val extract =
                extractProgram ?: return

            val blur =
                blurProgram ?: return

            val composite =
                compositeProgram ?: return

            GLES20.glDisable(
                GLES20.GL_DEPTH_TEST
            )

            GLES20.glDepthMask(false)

            GLES20.glDisable(
                GLES20.GL_BLEND
            )

            // Etap 1.
            // Wyodrebnienie jasnych obszarow.

            bindTarget(extraction)

            GLES20.glUseProgram(
                extract.id
            )

            bindTexture(
                source.texture,
                0,
                extract.source
            )

            GLES20.glUniform2f(
                extract.step,
                0.5f / source.width,
                0.5f / source.height
            )

            drawQuad(extract)

            // Etap 2.
            // Rozmycie poziome.

            blurPass(
                program = blur,
                input = extraction,
                output = horizontal,
                stepX =
                    1.5f / extraction.width,
                stepY = 0f
            )

            // Etap 3.
            // Rozmycie pionowe.

            blurPass(
                program = blur,
                input = horizontal,
                output = vertical,
                stepX = 0f,
                stepY =
                    1.5f / horizontal.height
            )

            // Etap 4.
            // Polaczenie sceny z poswiata.

            GLES20.glBindFramebuffer(
                GLES20.GL_FRAMEBUFFER,
                destinationFramebuffer
            )

            GLES20.glViewport(
                savedViewport[0],
                savedViewport[1],
                savedViewport[2],
                savedViewport[3]
            )

            GLES20.glUseProgram(
                composite.id
            )

            bindTexture(
                source.texture,
                0,
                composite.source
            )

            bindTexture(
                vertical.texture,
                1,
                composite.bloom
            )

            GLES20.glUniform1f(
                composite.strength,
                strength.coerceIn(
                    0f,
                    2f
                )
            )

            drawQuad(composite)

        } finally {

            capturing = false

            GLES20.glBindFramebuffer(
                GLES20.GL_FRAMEBUFFER,
                destinationFramebuffer
            )

            GLES20.glViewport(
                savedViewport[0],
                savedViewport[1],
                savedViewport[2],
                savedViewport[3]
            )

            GLES20.glActiveTexture(
                GLES20.GL_TEXTURE1
            )

            GLES20.glBindTexture(
                GLES20.GL_TEXTURE_2D,
                0
            )

            GLES20.glActiveTexture(
                GLES20.GL_TEXTURE0
            )

            GLES20.glBindTexture(
                GLES20.GL_TEXTURE_2D,
                0
            )

            GLES20.glDepthMask(true)

            GLES20.glEnable(
                GLES20.GL_DEPTH_TEST
            )

            GLES20.glDisable(
                GLES20.GL_BLEND
            )
        }
    }

    private fun blurPass(
        program: Program,
        input: Target,
        output: Target,
        stepX: Float,
        stepY: Float
    ) {

        bindTarget(output)

        GLES20.glUseProgram(
            program.id
        )

        bindTexture(
            input.texture,
            0,
            program.source
        )

        GLES20.glUniform2f(
            program.step,
            stepX,
            stepY
        )

        drawQuad(program)
    }

    private fun bindTarget(
        target: Target
    ) {

        GLES20.glBindFramebuffer(
            GLES20.GL_FRAMEBUFFER,
            target.framebuffer
        )

        GLES20.glViewport(
            0,
            0,
            target.width,
            target.height
        )
    }

    private fun bindTexture(
        texture: Int,
        unit: Int,
        uniform: Int
    ) {

        GLES20.glActiveTexture(
            GLES20.GL_TEXTURE0 + unit
        )

        GLES20.glBindTexture(
            GLES20.GL_TEXTURE_2D,
            texture
        )

        GLES20.glUniform1i(
            uniform,
            unit
        )
    }

    private fun drawQuad(
        program: Program
    ) {

        GLES20.glBindBuffer(
            GLES20.GL_ARRAY_BUFFER,
            0
        )

        quad.position(0)

        GLES20.glVertexAttribPointer(
            program.position,
            2,
            GLES20.GL_FLOAT,
            false,
            16,
            quad
        )

        GLES20.glEnableVertexAttribArray(
            program.position
        )

        quad.position(2)

        GLES20.glVertexAttribPointer(
            program.uv,
            2,
            GLES20.GL_FLOAT,
            false,
            16,
            quad
        )

        GLES20.glEnableVertexAttribArray(
            program.uv
        )

        GLES20.glDrawArrays(
            GLES20.GL_TRIANGLE_STRIP,
            0,
            4
        )

        GLES20.glDisableVertexAttribArray(
            program.position
        )

        GLES20.glDisableVertexAttribArray(
            program.uv
        )

        quad.position(0)
    }

    private fun createTarget(
        width: Int,
        height: Int,
        withDepth: Boolean
    ): Target {

        val texture = IntArray(1)
        val framebuffer = IntArray(1)
        val depth = IntArray(1)

        try {

            GLES20.glGenTextures(
                1,
                texture,
                0
            )

            check(texture[0] != 0)

            GLES20.glActiveTexture(
                GLES20.GL_TEXTURE0
            )

            GLES20.glBindTexture(
                GLES20.GL_TEXTURE_2D,
                texture[0]
            )

            GLES20.glTexParameteri(
                GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_MIN_FILTER,
                GLES20.GL_LINEAR
            )

            GLES20.glTexParameteri(
                GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_MAG_FILTER,
                GLES20.GL_LINEAR
            )

            GLES20.glTexParameteri(
                GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_WRAP_S,
                GLES20.GL_CLAMP_TO_EDGE
            )

            GLES20.glTexParameteri(
                GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_WRAP_T,
                GLES20.GL_CLAMP_TO_EDGE
            )

            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D,
                0,
                GLES20.GL_RGBA,
                width,
                height,
                0,
                GLES20.GL_RGBA,
                GLES20.GL_UNSIGNED_BYTE,
                null
            )

            GLES20.glGenFramebuffers(
                1,
                framebuffer,
                0
            )

            check(framebuffer[0] != 0)

            GLES20.glBindFramebuffer(
                GLES20.GL_FRAMEBUFFER,
                framebuffer[0]
            )

            GLES20.glFramebufferTexture2D(
                GLES20.GL_FRAMEBUFFER,
                GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D,
                texture[0],
                0
            )

            if (withDepth) {

                GLES20.glGenRenderbuffers(
                    1,
                    depth,
                    0
                )

                check(depth[0] != 0)

                GLES20.glBindRenderbuffer(
                    GLES20.GL_RENDERBUFFER,
                    depth[0]
                )

                GLES20.glRenderbufferStorage(
                    GLES20.GL_RENDERBUFFER,
                    GLES20.GL_DEPTH_COMPONENT16,
                    width,
                    height
                )

                GLES20.glFramebufferRenderbuffer(
                    GLES20.GL_FRAMEBUFFER,
                    GLES20.GL_DEPTH_ATTACHMENT,
                    GLES20.GL_RENDERBUFFER,
                    depth[0]
                )
            }

            val status =
                GLES20.glCheckFramebufferStatus(
                    GLES20.GL_FRAMEBUFFER
                )

            check(
                status ==
                    GLES20.GL_FRAMEBUFFER_COMPLETE
            ) {
                "Incomplete Bloom framebuffer: $status"
            }

            return Target(
                framebuffer[0],
                texture[0],
                depth[0],
                width,
                height
            )

        } catch (error: RuntimeException) {

            if (depth[0] != 0) {

                GLES20.glDeleteRenderbuffers(
                    1,
                    depth,
                    0
                )
            }

            if (framebuffer[0] != 0) {

                GLES20.glDeleteFramebuffers(
                    1,
                    framebuffer,
                    0
                )
            }

            if (texture[0] != 0) {

                GLES20.glDeleteTextures(
                    1,
                    texture,
                    0
                )
            }

            throw error
        }
    }

    private fun deleteTarget(
        target: Target?
    ) {

        if (target == null) return

        if (target.depth != 0) {

            GLES20.glDeleteRenderbuffers(
                1,
                intArrayOf(target.depth),
                0
            )
        }

        GLES20.glDeleteFramebuffers(
            1,
            intArrayOf(target.framebuffer),
            0
        )

        GLES20.glDeleteTextures(
            1,
            intArrayOf(target.texture),
            0
        )
    }

    fun release() {

        ready = false
        capturing = false

        deleteTarget(scene)
        deleteTarget(bright)
        deleteTarget(ping)
        deleteTarget(pong)

        scene = null
        bright = null
        ping = null
        pong = null

        extractProgram?.let {

            GLES20.glDeleteProgram(it.id)
        }

        blurProgram?.let {

            GLES20.glDeleteProgram(it.id)
        }

        compositeProgram?.let {

            GLES20.glDeleteProgram(it.id)
        }

        extractProgram = null
        blurProgram = null
        compositeProgram = null

        surfaceWidth = 0
        surfaceHeight = 0
    }

    private fun compileShader(
        type: Int,
        source: String
    ): Int {

        val shader =
            GLES20.glCreateShader(type)

        check(shader != 0)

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
                "Bloom shader error: $error"
            )
        }

        return shader
    }

    private fun createProgram(
        vertexSource: String,
        fragmentSource: String
    ): Int {

        var vertex = 0
        var fragment = 0
        var program = 0

        try {

            vertex = compileShader(
                GLES20.GL_VERTEX_SHADER,
                vertexSource
            )

            fragment = compileShader(
                GLES20.GL_FRAGMENT_SHADER,
                fragmentSource
            )

            program =
                GLES20.glCreateProgram()

            check(program != 0)

            GLES20.glAttachShader(
                program,
                vertex
            )

            GLES20.glAttachShader(
                program,
                fragment
            )

            GLES20.glLinkProgram(program)

            val status = IntArray(1)

            GLES20.glGetProgramiv(
                program,
                GLES20.GL_LINK_STATUS,
                status,
                0
            )

            check(status[0] != 0) {

                GLES20.glGetProgramInfoLog(
                    program
                )
            }

            return program

        } catch (error: RuntimeException) {

            if (program != 0) {

                GLES20.glDeleteProgram(
                    program
                )
            }

            throw error

        } finally {

            if (vertex != 0) {

                GLES20.glDeleteShader(vertex)
            }

            if (fragment != 0) {

                GLES20.glDeleteShader(fragment)
            }
        }
    }

    companion object {

        private const val TAG =
            "JarvisBloom"

        private const val VERTEX_SHADER = """
            attribute vec2 aPosition;
            attribute vec2 aUv;

            varying mediump vec2 vUv;

            void main() {

                vUv = aUv;

                gl_Position =
                    vec4(
                        aPosition,
                        0.0,
                        1.0
                    );
            }
        """

        private const val EXTRACT_SHADER = """
            precision mediump float;

            uniform sampler2D uSource;
            uniform vec2 uStep;

            varying mediump vec2 vUv;

            vec3 extractBright(
                vec3 color
            ) {

                float brightness =
                    max(
                        color.r,
                        max(
                            color.g,
                            color.b
                        )
                    );

                float threshold =
                    smoothstep(
                        0.52,
                        0.94,
                        brightness
                    );

                return
                    color * threshold;
            }

            void main() {

                vec3 color = vec3(0.0);

                color += extractBright(
                    texture2D(
                        uSource,
                        vUv +
                        vec2(
                            -uStep.x,
                            -uStep.y
                        )
                    ).rgb
                );

                color += extractBright(
                    texture2D(
                        uSource,
                        vUv +
                        vec2(
                            uStep.x,
                            -uStep.y
                        )
                    ).rgb
                );

                color += extractBright(
                    texture2D(
                        uSource,
                        vUv +
                        vec2(
                            -uStep.x,
                            uStep.y
                        )
                    ).rgb
                );

                color += extractBright(
                    texture2D(
                        uSource,
                        vUv +
                        vec2(
                            uStep.x,
                            uStep.y
                        )
                    ).rgb
                );

                gl_FragColor =
                    vec4(
                        color * 0.25,
                        1.0
                    );
            }
        """

        private const val BLUR_SHADER = """
            precision mediump float;

            uniform sampler2D uSource;
            uniform vec2 uStep;

            varying mediump vec2 vUv;

            void main() {

                vec3 result =
                    texture2D(
                        uSource,
                        vUv
                    ).rgb *
                    0.227027;

                result +=
                    texture2D(
                        uSource,
                        vUv +
                        uStep * 1.384615
                    ).rgb *
                    0.316216;

                result +=
                    texture2D(
                        uSource,
                        vUv -
                        uStep * 1.384615
                    ).rgb *
                    0.316216;

                result +=
                    texture2D(
                        uSource,
                        vUv +
                        uStep * 3.230769
                    ).rgb *
                    0.070270;

                result +=
                    texture2D(
                        uSource,
                        vUv -
                        uStep * 3.230769
                    ).rgb *
                    0.070270;

                gl_FragColor =
                    vec4(
                        result,
                        1.0
                    );
            }
        """

        private const val COMPOSITE_SHADER = """
            precision mediump float;

            uniform sampler2D uSource;
            uniform sampler2D uBloom;
            uniform float uStrength;

            varying mediump vec2 vUv;

            void main() {

                vec3 scene =
                    texture2D(
                        uSource,
                        vUv
                    ).rgb;

                vec3 bloom =
                    texture2D(
                        uBloom,
                        vUv
                    ).rgb;

                vec3 color =
                    scene +
                    bloom *
                    uStrength *
                    (1.0 - scene * 0.35);

                gl_FragColor =
                    vec4(
                        clamp(
                            color,
                            0.0,
                            1.0
                        ),
                        1.0
                    );
            }
        """
    }
}
