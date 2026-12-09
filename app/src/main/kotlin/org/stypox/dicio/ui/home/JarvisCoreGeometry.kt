package org.stypox.dicio.ui.home

internal object JarvisCoreGeometry {

    enum class Material {

        DARK,

        STEEL,

        TITANIUM,

        POLISHED,

        ENERGY
    }

    sealed class Primitive {

        data class Ring(

            val radius: Float,

            val width: Float,

            val depth: Float,

            val z: Float,

            val start: Float,

            val sweep: Float

        ) : Primitive()

        data class Brace(

            val angle: Float,

            val inner: Float,

            val outer: Float,

            val innerWidth: Float,

            val outerWidth: Float,

            val back: Float,

            val front: Float

        ) : Primitive()

        data class Bolt(

            val distance: Float,

            val angle: Float,

            val radius: Float,

            val back: Float,

            val front: Float,

            val sides: Int

        ) : Primitive()
    }

    data class Batch(

        val material: Material,

        val primitives: List<Primitive>
    )

    private class Builder(

        private val primitives:
            MutableList<Primitive>

    ) {

        fun ring(

            radius: Float,

            width: Float,

            depth: Float,

            z: Float,

            start: Float = 0f,

            sweep: Float = 360f

        ) {

            primitives.add(

                Primitive.Ring(

                    radius,

                    width,

                    depth,

                    z,

                    start,

                    sweep
                )
            )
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

            primitives.add(

                Primitive.Brace(

                    angle,

                    inner,

                    outer,

                    innerWidth,

                    outerWidth,

                    back,

                    front
                )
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

            primitives.add(

                Primitive.Bolt(

                    distance,

                    angle,

                    radius,

                    back,

                    front,

                    sides
                )
            )
        }
    }

    fun create(): List<Batch> {

        val layers = linkedMapOf<
            Material,
            MutableList<Primitive>
        >()

        fun add(

            material: Material,

            geometry: Builder.() -> Unit

        ) {

            val primitives =
                layers.getOrPut(material) {

                    mutableListOf()
                }

            Builder(primitives).geometry()
        }

        // Gleboka konstrukcja nosna.

        add(Material.DARK) {

            ring(
                0.57f,
                0.31f,
                0.10f,
                -0.14f
            )

            ring(
                0.81f,
                0.065f,
                0.13f,
                -0.025f
            )

            ring(
                0.315f,
                0.065f,
                0.09f,
                0.025f
            )

            ring(
                0.735f,
                0.040f,
                0.085f,
                0.015f
            )
        }

        // Metalowe obrecze konstrukcji.

        add(Material.STEEL) {

            ring(
                0.855f,
                0.027f,
                0.075f,
                0.075f
            )

            ring(
                0.770f,
                0.028f,
                0.065f,
                0.075f
            )

            ring(
                0.350f,
                0.028f,
                0.065f,
                0.115f
            )

            ring(
                0.405f,
                0.018f,
                0.045f,
                0.035f
            )
        }

        // Dwanascie komor energetycznych.

        for (i in 0 until 12) {

            val a = i * 30f

            add(Material.DARK) {

                ring(
                    0.565f,
                    0.158f,
                    0.045f,
                    -0.005f,
                    a + 2f,
                    26f
                )
            }

            add(Material.STEEL) {

                ring(
                    0.715f,
                    0.019f,
                    0.040f,
                    0.105f,
                    a + 3f,
                    24f
                )

                ring(
                    0.415f,
                    0.018f,
                    0.040f,
                    0.105f,
                    a + 3f,
                    24f
                )

                brace(

                    a + 2.4f,

                    0.405f,

                    0.735f,

                    0.011f,

                    0.020f,

                    -0.015f,

                    0.145f
                )
            }

            // Swiatlo wewnatrz zaglebionych komor.

            add(Material.ENERGY) {

                ring(

                    0.565f,

                    0.105f,

                    0.010f,

                    0.047f,

                    a + 6f,

                    18f
                )

                ring(

                    0.684f,

                    0.007f,

                    0.004f,

                    0.072f,

                    a + 7f,

                    16f
                )

                ring(

                    0.448f,

                    0.007f,

                    0.004f,

                    0.072f,

                    a + 7f,

                    16f
                )
            }

            // Drobne zebra i kanaly pomiedzy nimi.

            add(Material.DARK) {

                for (j in 0 until 15) {

                    ring(

                        0.565f,

                        0.106f,

                        0.007f,

                        0.066f,

                        a + 6.4f + j * 1.15f,

                        0.34f
                    )
                }

                ring(

                    0.565f,

                    0.004f,

                    0.008f,

                    0.067f,

                    a + 6f,

                    18f
                )
            }

            add(Material.TITANIUM) {

                ring(

                    0.720f,

                    0.008f,

                    0.015f,

                    0.147f,

                    a + 4f,

                    22f
                )

                ring(

                    0.410f,

                    0.007f,

                    0.015f,

                    0.147f,

                    a + 4f,

                    22f
                )

                bolt(

                    0.747f,

                    a + 15f,

                    0.012f,

                    0.12f,

                    0.154f
                )
            }
        }

        // Szesc glownych wspornikow rdzenia.

        for (i in 0 until 6) {

            val a = 90f + i * 60f

            // Dolne gniazda montazowe.

            add(Material.DARK) {

                brace(

                    a,

                    0.33f,

                    0.865f,

                    0.044f,

                    0.080f,

                    0.075f,

                    0.195f
                )
            }

            // Konstrukcja stalowa.

            add(Material.STEEL) {

                brace(

                    a,

                    0.34f,

                    0.855f,

                    0.038f,

                    0.072f,

                    0.160f,

                    0.255f
                )

                brace(

                    a,

                    0.735f,

                    0.875f,

                    0.055f,

                    0.073f,

                    0.135f,

                    0.288f
                )
            }

            // Gorne powierzchnie metalowe.

            add(Material.TITANIUM) {

                brace(

                    a,

                    0.355f,

                    0.820f,

                    0.024f,

                    0.053f,

                    0.245f,

                    0.310f
                )

                brace(

                    a,

                    0.735f,

                    0.862f,

                    0.048f,

                    0.060f,

                    0.275f,

                    0.328f
                )
            }

            // Ciemne wstawki konstrukcyjne.

            add(Material.DARK) {

                brace(

                    a,

                    0.405f,

                    0.705f,

                    0.008f,

                    0.012f,

                    0.309f,

                    0.316f
                )

                bolt(

                    0.780f,

                    a,

                    0.028f,

                    0.325f,

                    0.337f,

                    12
                )

                bolt(

                    0.375f,

                    a,

                    0.018f,

                    0.307f,

                    0.318f,

                    12
                )
            }

            // Polerowane sruby mocujace.

            add(Material.POLISHED) {

                bolt(

                    0.780f,

                    a,

                    0.017f,

                    0.337f,

                    0.354f
                )

                bolt(

                    0.375f,

                    a,

                    0.011f,

                    0.318f,

                    0.334f
                )

                for (side in listOf(-1f, 1f)) {

                    brace(

                        a + side * 3.2f,

                        0.475f,

                        0.715f,

                        0.003f,

                        0.005f,

                        0.304f,

                        0.315f
                    )
                }
            }

            // Niewielkie kontrolki wspornikow.

            add(Material.ENERGY) {

                ring(

                    0.825f,

                    0.010f,

                    0.004f,

                    0.332f,

                    a - 1.8f,

                    3.6f
                )
            }
        }

        // Segmentowana obudowa zewnetrzna rdzenia.

        add(Material.TITANIUM) {

            for (i in 0 until 24) {

                ring(

                    0.835f,

                    0.031f,

                    0.028f,

                    0.170f,

                    i * 15f + 1.2f,

                    11.6f
                )
            }
        }

        add(Material.DARK) {

            for (i in 0 until 24) {

                val a = i * 15f

                for (j in 0 until 3) {

                    ring(

                        0.795f,

                        0.008f,

                        0.006f,

                        0.149f,

                        a + 3f + j * 2.5f,

                        1.2f
                    )
                }
            }
        }

        add(Material.POLISHED) {

            ring(
                0.880f,
                0.006f,
                0.012f,
                0.150f
            )

            ring(
                0.791f,
                0.006f,
                0.010f,
                0.205f
            )

            for (i in 0 until 24) {

                bolt(

                    0.837f,

                    i * 15f + 7f,

                    0.010f,

                    0.195f,

                    0.217f
                )
            }
        }

        // Wielostopniowa obudowa kuli energetycznej.

        add(Material.DARK) {

            ring(
                0.304f,
                0.041f,
                0.065f,
                0.160f
            )

            ring(
                0.257f,
                0.022f,
                0.036f,
                0.245f
            )
        }

        add(Material.STEEL) {

            ring(
                0.345f,
                0.019f,
                0.045f,
                0.225f
            )

            ring(
                0.288f,
                0.016f,
                0.026f,
                0.265f
            )

            for (i in 0 until 24) {

                ring(

                    0.319f,

                    0.017f,

                    0.012f,

                    0.275f,

                    i * 15f + 1.5f,

                    10.5f
                )
            }
        }

        add(Material.POLISHED) {

            ring(
                0.361f,
                0.006f,
                0.010f,
                0.258f
            )

            ring(
                0.282f,
                0.005f,
                0.008f,
                0.295f
            )

            ring(
                0.240f,
                0.004f,
                0.007f,
                0.275f
            )
        }

        // Delikatne swietlne znaczniki wokol jadra.

        add(Material.ENERGY) {

            for (i in 0 until 36) {

                ring(

                    0.300f,

                    0.005f,

                    0.003f,

                    0.298f,

                    i * 10f + 2f,

                    3.4f
                )
            }

            for (i in 0 until 24) {

                ring(

                    0.252f,

                    0.004f,

                    0.004f,

                    0.282f,

                    i * 15f + 2f,

                    8f
                )

                ring(

                    0.808f,

                    0.007f,

                    0.004f,

                    0.209f,

                    i * 15f + 4f,

                    5f
                )
            }
        }

        return layers.map {

            (material, primitives) ->

            Batch(

                material,

                primitives.toList()
            )
        }
    }
}
