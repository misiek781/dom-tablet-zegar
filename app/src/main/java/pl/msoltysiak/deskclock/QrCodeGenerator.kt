package pl.msoltysiak.deskclock

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Mały generator QR bez zależności zewnętrznych.
 *
 * Obsługuje tryb bajtowy UTF-8, korekcję błędów M i wersje 1–3. To daje do
 * 42 bajtów danych, czyli z zapasem wystarcza dla lokalnych adresów
 * http://IP:port używanych przez DeskClock. Generator wybiera najmniejszą
 * pasującą wersję i najlepszą z ośmiu masek według kar ze specyfikacji QR.
 * Osobne 18-bitowe pole informacji o wersji występuje dopiero od QR v7,
 * więc dla używanych tu wersji 1–3 zgodnie ze standardem nie jest rysowane.
 */
object QrCodeGenerator {
    private const val QUIET_ZONE_MODULES = 4
    private val dataCodewords = intArrayOf(0, 16, 28, 44)
    private val errorCodewords = intArrayOf(0, 10, 16, 26)
    private val byteCapacities = intArrayOf(0, 14, 26, 42)

    data class Code internal constructor(
        val version: Int,
        val modules: Array<BooleanArray>
    ) {
        val size: Int get() = modules.size
    }

    fun encode(text: String): Code {
        val bytes = text.toByteArray(Charsets.UTF_8)
        val version = (1..3).firstOrNull { bytes.size <= byteCapacities[it] }
            ?: throw IllegalArgumentException("Tekst QR jest za długi: maksymalnie 42 bajty UTF-8")
        val data = makeDataCodewords(bytes, dataCodewords[version])
        val ecc = reedSolomonRemainder(data, errorCodewords[version])
        val allCodewords = ByteArray(data.size + ecc.size)
        System.arraycopy(data, 0, allCodewords, 0, data.size)
        System.arraycopy(ecc, 0, allCodewords, data.size, ecc.size)
        return Matrix(version).build(allCodewords)
    }

    /** Rysuje czarne moduły na białym tle, zawsze z quiet zone równym 4 moduły. */
    fun createBitmap(text: String, requestedSizePx: Int): Bitmap {
        val code = encode(text)
        val totalModules = code.size + QUIET_ZONE_MODULES * 2
        val sizePx = max(totalModules, requestedSizePx)
        val scale = max(1, sizePx / totalModules)
        val drawnSize = totalModules * scale
        val offset = (sizePx - drawnSize) / 2

        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val paint = Paint().apply {
            color = Color.BLACK
            style = Paint.Style.FILL
            isAntiAlias = false
        }
        for (y in 0 until code.size) {
            for (x in 0 until code.size) {
                if (!code.modules[y][x]) continue
                val left = offset + (x + QUIET_ZONE_MODULES) * scale
                val top = offset + (y + QUIET_ZONE_MODULES) * scale
                canvas.drawRect(
                    left.toFloat(),
                    top.toFloat(),
                    (left + scale).toFloat(),
                    (top + scale).toFloat(),
                    paint
                )
            }
        }
        return bitmap
    }

    private fun makeDataCodewords(data: ByteArray, capacityCodewords: Int): ByteArray {
        val bits = BitBuffer()
        bits.append(0x4, 4) // byte mode
        bits.append(data.size, 8) // wersje 1–9 używają 8-bitowego licznika
        data.forEach { bits.append(it.toInt() and 0xFF, 8) }

        val capacityBits = capacityCodewords * 8
        repeat(min(4, capacityBits - bits.size)) { bits.append(0, 1) }
        while (bits.size % 8 != 0) bits.append(0, 1)
        var pad = 0
        while (bits.size < capacityBits) {
            bits.append(if (pad++ % 2 == 0) 0xEC else 0x11, 8)
        }
        return bits.toByteArray()
    }

    private fun reedSolomonRemainder(data: ByteArray, degree: Int): ByteArray {
        val divisor = reedSolomonDivisor(degree)
        val result = ByteArray(degree)
        data.forEach { value ->
            val factor = (value.toInt() xor result[0].toInt()) and 0xFF
            for (i in 0 until degree - 1) result[i] = result[i + 1]
            result[degree - 1] = 0
            for (i in divisor.indices) {
                result[i] = ((result[i].toInt() and 0xFF) xor gfMultiply(divisor[i].toInt() and 0xFF, factor)).toByte()
            }
        }
        return result
    }

    private fun reedSolomonDivisor(degree: Int): ByteArray {
        val result = ByteArray(degree)
        result[degree - 1] = 1
        var root = 1
        repeat(degree) {
            for (i in result.indices) {
                result[i] = gfMultiply(result[i].toInt() and 0xFF, root).toByte()
                if (i + 1 < result.size) {
                    result[i] = ((result[i].toInt() and 0xFF) xor (result[i + 1].toInt() and 0xFF)).toByte()
                }
            }
            root = gfMultiply(root, 0x02)
        }
        return result
    }

    private fun gfMultiply(xValue: Int, yValue: Int): Int {
        var x = xValue
        var y = yValue
        var result = 0
        repeat(8) {
            if ((y and 1) != 0) result = result xor x
            y = y ushr 1
            x = x shl 1
            if ((x and 0x100) != 0) x = x xor 0x11D
        }
        return result and 0xFF
    }

    private class BitBuffer {
        private val values = ArrayList<Boolean>()
        val size: Int get() = values.size

        fun append(value: Int, length: Int) {
            require(length in 0..31 && (length == 31 || value ushr length == 0))
            for (i in length - 1 downTo 0) values += ((value ushr i) and 1) != 0
        }

        fun toByteArray(): ByteArray {
            require(values.size % 8 == 0)
            return ByteArray(values.size / 8) { index ->
                var value = 0
                for (i in 0 until 8) if (values[index * 8 + i]) value = value or (1 shl (7 - i))
                value.toByte()
            }
        }
    }

    private class Matrix(private val version: Int) {
        private val size = version * 4 + 17
        private val modules = Array(size) { BooleanArray(size) }
        private val function = Array(size) { BooleanArray(size) }

        fun build(codewords: ByteArray): Code {
            drawFunctionPatterns()
            drawCodewords(codewords)

            var bestMask = 0
            var bestPenalty = Int.MAX_VALUE
            for (mask in 0..7) {
                applyMask(mask)
                drawFormatBits(mask)
                val penalty = penaltyScore()
                if (penalty < bestPenalty) {
                    bestPenalty = penalty
                    bestMask = mask
                }
                applyMask(mask)
            }
            applyMask(bestMask)
            drawFormatBits(bestMask)
            return Code(version, Array(size) { modules[it].clone() })
        }

        private fun drawFunctionPatterns() {
            for (i in 0 until size) {
                setFunction(6, i, i % 2 == 0)
                setFunction(i, 6, i % 2 == 0)
            }
            drawFinder(3, 3)
            drawFinder(size - 4, 3)
            drawFinder(3, size - 4)

            val centers = when (version) {
                1 -> intArrayOf()
                2 -> intArrayOf(6, 18)
                else -> intArrayOf(6, 22)
            }
            for (y in centers) for (x in centers) {
                if (!function[y][x]) drawAlignment(x, y)
            }

            drawFormatBits(0) // jednocześnie rezerwuje obszar informacji formatu
            setFunction(8, size - 8, true) // stały ciemny moduł
        }

        private fun drawFinder(centerX: Int, centerY: Int) {
            for (dy in -4..4) for (dx in -4..4) {
                val x = centerX + dx
                val y = centerY + dy
                if (x !in 0 until size || y !in 0 until size) continue
                val distance = max(abs(dx), abs(dy))
                setFunction(x, y, distance != 2 && distance != 4)
            }
        }

        private fun drawAlignment(centerX: Int, centerY: Int) {
            for (dy in -2..2) for (dx in -2..2) {
                setFunction(centerX + dx, centerY + dy, max(abs(dx), abs(dy)) != 1)
            }
        }

        private fun drawFormatBits(mask: Int) {
            // Poziom korekcji M ma dwubitowy kod 00.
            val data = mask
            var remainder = data shl 10
            val generator = 0x537
            for (i in 14 downTo 10) {
                if (((remainder ushr i) and 1) != 0) remainder = remainder xor (generator shl (i - 10))
            }
            val bits = ((data shl 10) or remainder) xor 0x5412
            fun bit(index: Int): Boolean = ((bits ushr index) and 1) != 0

            for (i in 0..5) setFunction(8, i, bit(i))
            setFunction(8, 7, bit(6))
            setFunction(8, 8, bit(7))
            setFunction(7, 8, bit(8))
            for (i in 9..14) setFunction(14 - i, 8, bit(i))

            for (i in 0..7) setFunction(size - 1 - i, 8, bit(i))
            for (i in 8..14) setFunction(8, size - 15 + i, bit(i))
            setFunction(8, size - 8, true)
        }

        private fun drawCodewords(data: ByteArray) {
            var bitIndex = 0
            var right = size - 1
            while (right >= 1) {
                if (right == 6) right = 5
                for (vertical in 0 until size) {
                    val y = if (((right + 1) and 2) == 0) size - 1 - vertical else vertical
                    for (offset in 0..1) {
                        val x = right - offset
                        if (function[y][x]) continue
                        modules[y][x] = if (bitIndex < data.size * 8) {
                            val value = data[bitIndex ushr 3].toInt() and 0xFF
                            ((value ushr (7 - (bitIndex and 7))) and 1) != 0
                        } else false // bity resztowe dla wersji 2 i 3
                        bitIndex++
                    }
                }
                right -= 2
            }
            check(bitIndex >= data.size * 8)
        }

        private fun applyMask(mask: Int) {
            for (y in 0 until size) for (x in 0 until size) {
                if (!function[y][x] && maskBit(mask, x, y)) modules[y][x] = !modules[y][x]
            }
        }

        private fun maskBit(mask: Int, x: Int, y: Int): Boolean = when (mask) {
            0 -> (x + y) % 2 == 0
            1 -> y % 2 == 0
            2 -> x % 3 == 0
            3 -> (x + y) % 3 == 0
            4 -> (x / 3 + y / 2) % 2 == 0
            5 -> x * y % 2 + x * y % 3 == 0
            6 -> (x * y % 2 + x * y % 3) % 2 == 0
            7 -> ((x + y) % 2 + x * y % 3) % 2 == 0
            else -> throw IllegalArgumentException("Nieprawidłowa maska QR")
        }

        private fun penaltyScore(): Int {
            var result = 0
            for (y in 0 until size) result += linePenalty(BooleanArray(size) { x -> modules[y][x] })
            for (x in 0 until size) result += linePenalty(BooleanArray(size) { y -> modules[y][x] })

            for (y in 0 until size - 1) for (x in 0 until size - 1) {
                val value = modules[y][x]
                if (modules[y][x + 1] == value && modules[y + 1][x] == value && modules[y + 1][x + 1] == value) result += 3
            }

            val black = modules.sumOf { row -> row.count { it } }
            result += abs(black * 20 - size * size * 10) / (size * size) * 10
            return result
        }

        private fun linePenalty(line: BooleanArray): Int {
            var result = 0
            var runLength = 1
            for (i in 1 until line.size) {
                if (line[i] == line[i - 1]) {
                    runLength++
                    if (runLength == 5) result += 3 else if (runLength > 5) result++
                } else runLength = 1
            }
            for (i in 0..line.size - 11) {
                val leftQuiet = !line[i] && !line[i + 1] && !line[i + 2] && !line[i + 3] &&
                    line[i + 4] && !line[i + 5] && line[i + 6] && line[i + 7] && line[i + 8] && !line[i + 9] && line[i + 10]
                val rightQuiet = line[i] && !line[i + 1] && line[i + 2] && line[i + 3] && line[i + 4] &&
                    !line[i + 5] && line[i + 6] && !line[i + 7] && !line[i + 8] && !line[i + 9] && !line[i + 10]
                if (leftQuiet || rightQuiet) result += 40
            }
            return result
        }

        private fun setFunction(x: Int, y: Int, dark: Boolean) {
            modules[y][x] = dark
            function[y][x] = true
        }
    }
}
