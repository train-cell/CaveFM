package com.cavefm.remote

import kotlin.math.abs

/** Byte mode QR version 4, error correction L, mask 0. Single RS block of 80 + 20 bytes. */
object SimpleQrMatrix {
    private const val N = 33

    fun encode(data: String): Array<BooleanArray> {
        val bytes = data.toByteArray(Charsets.US_ASCII)
        require(bytes.size <= 78 && bytes.toString(Charsets.US_ASCII) == data)
        val bits = mutableListOf<Boolean>()

        fun put(
            v: Int,
            length: Int,
        ) {
            for (i in length - 1 downTo 0)bits.add((v ushr i) and 1 != 0)
        }
        put(4, 4)
        put(bytes.size, 8)
        bytes.forEach { put(it.toInt(), 8) }
        put(0, 4)
        var pad = 0
        while (bits.size < 640)put(if (pad++ % 2 == 0)236 else 17, 8)
        val words = bits.chunked(8).map { chunk -> chunk.fold(0) { acc, b -> acc * 2 + if (b)1 else 0 } }
        correction(words).forEach { put(it, 8) }
        val grid = Array(N) { BooleanArray(N) }
        val fixed = Array(N) { BooleanArray(N) }

        fun mark(
            x: Int,
            y: Int,
            dark: Boolean,
        ) {
            if (x in 0 until N && y in 0 until N) {
                fixed[y][x] = true
                grid[y][x] = dark
            }
        }
        for (i in 0 until N) {
            mark(6, i, i % 2 == 0)
            mark(i, 6, i % 2 == 0)
        }

        fun square(
            cx: Int,
            cy: Int,
            r: Int,
        ) {
            for (x in -r..r) {
                for (y in -r..r) {
                    val d = maxOf(abs(x), abs(y))
                    mark(cx + x, cy + y, if (r == 4)d != 2 && d != 4 else d != 1)
                }
            }
        }
        square(3, 3, 4)
        square(N - 4, 3, 4)
        square(3, N - 4, 4)
        square(26, 26, 2)

        fun format(i: Int) = ((0x77c4 ushr i) and 1) == 1
        for (i in 0..5)mark(8, i, format(i))
        mark(8, 7, format(6))
        mark(8, 8, format(7))
        mark(7, 8, format(8))
        for (i in 9..14)mark(14 - i, 8, format(i))
        for (i in 0..7)mark(N - 1 - i, 8, format(i))
        for (i in 8..14)mark(8, N - 15 + i, format(i))
        mark(8, N - 8, true)
        var index = 0
        var right = N - 1
        var up = true
        while (right > 0) {
            if (right == 6)right--
            for (i in 0 until N) {
                val y = if (up)N - 1 - i else i
                for (x in right downTo right - 1) {
                    if (!fixed[y][x]) {
                        grid[y][x] = (bits.getOrNull(index++) ?: false) xor ((x + y) % 2 == 0)
                    }
                }
            }
            right -= 2
            up = !up
        }
        check(index == 807)
        return grid
    }

    private fun multiply(
        a: Int,
        b: Int,
    ): Int {
        var n = a
        var out = 0
        repeat(8) { i ->
            if ((b ushr i) and 1 != 0)out = out xor n
            n = n shl 1
            if (n >= 256)n = n xor 0x11d
        }
        return out
    }

    private fun correction(words: List<Int>): IntArray {
        val poly = IntArray(21)
        poly[0] = 1
        var root = 1
        repeat(20) { i ->
            for (j in i + 1 downTo 1)poly[j] = poly[j] xor multiply(poly[j - 1], root)
            root = multiply(root, 2)
        }
        val result = IntArray(20)
        for (word in words) {
            val factor = word xor result[0]
            for (i in result.indices)result[i] = result.getOrElse(i + 1) { 0 } xor multiply(poly[i + 1], factor)
        }
        return result
    }
}
